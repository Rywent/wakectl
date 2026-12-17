#!/usr/bin/env python3
"""Прошивка, настройка и диагностика Wakectl на ESP32-C3 по USB."""
import argparse
import getpass
import json
from pathlib import Path
import re
import struct
import subprocess
import sys
import tempfile
import time

BUILD_DIR = Path(__file__).parent / "build"
DEFAULT_INSTALL = BUILD_DIR / "firmware.install.bin"
DEFAULT_UPDATE = BUILD_DIR / "firmware.update.bin"
DEVICE_ID = re.compile(r"[A-Za-z0-9_-]{1,48}")
DNS_LABEL = re.compile(r"[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")


def choose_port(value, ports):
    if value:
        return value
    esp = [p for p in ports if p.vid == 0x303A and p.pid == 0x1001]
    usb = [p for p in ports if p.vid is not None]
    candidates = esp or usb
    if len(candidates) == 1:
        return candidates[0].device
    available = ", ".join(p.device for p in ports) or "нет"
    raise ValueError(f"Укажите --port. Доступные порты: {available}")


def validate(config):
    ssid = config["ssid"]
    password = config["wifiPassword"]
    if not 1 <= len(ssid.encode()) <= 32 or "\0" in ssid:
        raise ValueError("SSID должен содержать 1–32 байта UTF-8")
    if "\0" in password or (password and not 8 <= len(password.encode()) <= 63):
        raise ValueError("Для защищённой сети пароль Wi-Fi должен содержать 8–63 байта")
    mac = config["mac"]
    if (not re.fullmatch(r"(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}", mac)
            or int(mac[:2], 16) & 1 or mac == "00:00:00:00:00:00"):
        raise ValueError("Введите unicast MAC проводного адаптера ПК")
    host = config["host"]
    if not host:
        return
    if len(host) > 253 or not all(DNS_LABEL.fullmatch(label) for label in host.split(".")):
        raise ValueError("Введите DNS-имя брокера без схемы и порта")
    if not 1 <= config["port"] <= 65535:
        raise ValueError("Порт должен быть в диапазоне 1–65535")
    if not DEVICE_ID.fullmatch(config["device"]):
        raise ValueError("ID устройства: 1–48 букв ASCII, цифр, '-' или '_'")
    for field, maximum in (("user", 128), ("password", 256)):
        value = config[field]
        if (field == "user" and not value) or "\0" in value or len(value.encode()) > maximum:
            raise ValueError(f"Недопустимая длина или символы в поле MQTT {field}")


def settings():
    config = dict(
        ssid=input("Домашний Wi-Fi 2.4 GHz (SSID): "),
        wifiPassword=getpass.getpass("Пароль Wi-Fi (Enter для открытой сети): "),
        mac=input("MAC проводного адаптера ПК: ").strip().upper().replace("-", ":"),
        host=input("DNS-имя MQTT-брокера (Enter для режима USB): ").strip(),
    )
    if config["host"]:
        config.update(
            port=int(input("TLS-порт MQTT [8883]: ").strip() or "8883"),
            device=input("ID устройства [home-pc]: ").strip() or "home-pc",
            user=input("Пользователь MQTT для ESP32: ").strip(),
            password=getpass.getpass("Пароль MQTT (Enter для подключения без пароля): "),
        )
    validate(config)
    return encode_config(b"CONFIG ", config)


def encode_config(prefix, config):
    command = prefix + json.dumps(config, ensure_ascii=False, separators=(",", ":")).encode()
    if len(command) > 2048:
        raise ValueError("Настройки слишком длинные")
    return command


def partial_settings(args):
    config = {
        name: value for name, value in {
            "ssid": args.wifi_ssid,
            "mac": args.mac.strip().upper().replace("-", ":") if args.mac is not None else None,
            "host": args.broker_host.strip() if args.broker_host is not None else None,
            "port": args.broker_port,
            "device": args.device_id,
            "user": args.mqtt_user,
        }.items() if value is not None
    }
    if args.wifi_password:
        value = getpass.getpass("Новый пароль Wi-Fi: ")
        if not value:
            raise ValueError("Для открытой сети явным образом передайте --open-wifi")
        config["wifiPassword"] = value
    elif args.open_wifi:
        config["wifiPassword"] = ""
    if args.mqtt_password:
        config["password"] = getpass.getpass("Новый пароль MQTT (Enter для удаления пароля): ")
    if not config:
        raise ValueError("Передайте хотя бы один флаг настройки для set")
    return encode_config(b"PATCH ", config)


def partitions(table):
    entries = {}
    for offset in range(0, len(table) - 31, 32):
        magic, kind, subtype, address, size, label, _flags = struct.unpack_from("<HBBLL16sL", table, offset)
        if magic != 0x50AA:
            break
        entries[label.split(b"\0", 1)[0]] = (kind, subtype, address, size)
    return entries


def update_firmware(port, app):
    table = app.with_name(f"{app.stem}.partitions.bin")
    if not app.is_file() or not table.is_file():
        raise ValueError(f"Нужны образ приложения {app} и таблица разделов {table}")
    expected = table.read_bytes()
    if not 0 < len(expected) <= 0x1000:
        raise ValueError("Некорректный размер таблицы разделов")
    layout = partitions(expected)
    app0 = layout.get(b"app0")
    if (app0 is None or app0[:3] != (0, 16, 0x10000)
            or not 0 < app.stat().st_size <= app0[3]):
        raise ValueError("Образ приложения не подходит для раздела app0")

    tool = [sys.executable, "-m", "esptool", "--chip", "esp32c3", "--port", port]
    with tempfile.TemporaryDirectory(prefix="wakectl-update-") as work:
        current = Path(work) / "partitions.bin"
        subprocess.run([*tool, "read-flash", "0x8000", "0x1000", str(current)], check=True)
        if current.stat().st_size != 0x1000 or not current.read_bytes().startswith(expected):
            raise ValueError("Таблица разделов ESP32 отличается. Flash осталась без изменений.")
    subprocess.run([*tool, "write-flash", "0x10000", str(app)], check=True)
    print("Образ приложения установлен. Проверьте status.")


def expect(usb, prefix, timeout):
    deadline = time.monotonic() + timeout
    pending = bytearray()
    while time.monotonic() < deadline:
        chunk = usb.readline(512)
        pending.extend(chunk)
        if not chunk.endswith(b"\n"):
            if len(pending) > 1024:
                pending.clear()
            continue
        reply = bytes(pending).strip()
        pending.clear()
        if reply.startswith(prefix):
            return reply
    return b""


def send_config(usb, command):
    payload = command + b"\n"
    # Older builds use a 256-byte USB CDC receive queue that drops bytes when full.
    for offset in range(0, len(payload), 32):
        usb.write(payload[offset:offset + 32])
        if offset + 32 < len(payload):
            time.sleep(0.06)


def parse_ap_info(reply):
    match = (re.fullmatch(rb"AP INFO (Wakectl-[0-9a-f]{24}) ([A-HJ-NP-Z2-9]{8})", reply)
             or re.fullmatch(rb"AP INFO (Wakectl-[0-9A-F]{6}) ([A-HJ-NP-Z2-9]{18})", reply))
    if not match:
        raise ValueError("ESP32 не прислала данные точки Wi-Fi. Проверьте версию прошивки.")
    return tuple(value.decode("ascii") for value in match.groups())


def exchange(usb, action, command):
    for _ in range(12):
        # A previous interrupted write may have left an unfinished serial line.
        usb.write(b"\nPING\n")
        if expect(usb, b"WAKECTL READY", 0.6):
            break
    else:
        raise ValueError("Плата не отвечает. Проверьте порт, кабель с передачей данных и прошивку.")

    if action == "wake":
        for _ in range(25):
            usb.write(b"NETWORK\n")
            if expect(usb, b"NETWORK ", 1) == b"NETWORK READY":
                break
            time.sleep(0.5)
        else:
            raise ValueError("ESP32 не подключилась к Wi-Fi. Проверьте SSID и пароль через configure.")

    if action in ("configure", "set"):
        send_config(usb, command)
    else:
        usb.write(command + b"\n")
    if action == "pair-info":
        match = re.fullmatch(rb"PAIR INFO ([0-9a-f]{64})", expect(usb, b"PAIR ", 8))
        if not match:
            raise ValueError("ESP32 не выдала ключ привязки. Проверьте версию прошивки.")
        print(f"Ключ привязки для Android (храните как пароль): {match[1].decode('ascii')}")
        return
    if action == "ap-info":
        name, password = parse_ap_info(expect(usb, b"AP ", 8))
        print(f"Имя точки Wi-Fi ESP32: {name}")
        print(f"Пароль точки Wi-Fi ESP32: {password}")
        return
    if action in ("ap-start", "ap-close"):
        expected = b"AP STARTED" if action == "ap-start" else b"AP CLOSED"
        if expect(usb, b"AP ", 12) != expected:
            raise ValueError("ESP32 не подтвердила команду. Проверьте версию прошивки и состояние режима настройки.")
        print("Точка Wi-Fi открыта. Для имени и пароля используйте ap-info." if action == "ap-start"
              else "Точка Wi-Fi закрыта. Неподтверждённые изменения отменены.")
        return
    prefix = {"configure": b"CONFIG ", "set": b"CONFIG ", "wake": b"WAKE ", "status": b"DIAG "}[action]
    reply = expect(usb, prefix, 5)
    if action == "status" and reply.startswith(b"DIAG "):
        print(reply.decode(errors="replace"))
        counters = expect(usb, b"COUNTERS ", 1)
        if counters:
            print(counters.decode(errors="replace"))
            mqtt = expect(usb, b"MQTT_DIAG ", 1)
            if mqtt:
                print(mqtt.decode(errors="replace"))
    elif reply == b"CONFIG OK":
        print("Настройки сохранены. Плата перезапускается.")
    elif reply == b"WAKE SENT":
        print("Magic Packet отправлен. Проверьте включение ПК.")
    else:
        errors = {
            b"CONFIG INVALID": "Прошивка отклонила конфигурацию",
            b"CONFIG TOO LONG": "Конфигурация превышает лимит",
            b"CONFIG BUSY": "Сначала дождитесь завершения настройки по Wi-Fi или вызовите ap-close.",
            b"CONFIG MISSING": "Нет сохранённых настроек. Сначала выполните configure.",
            b"CONFIG WRITE FAILED": "Плата не смогла сохранить конфигурацию в NVS",
            b"WAKE FAILED": "Плата не смогла отправить Magic Packet",
        }
        missing = {
            "configure": "ESP32 ответила на PING, но не подтвердила запись по USB. Проверьте status перед повтором.",
            "set": "ESP32 не подтвердила частичное обновление. Проверьте, что прошивка поддерживает set.",
            "wake": "ESP32 не подтвердила отправку Magic Packet по USB.",
            "status": "ESP32 не ответила на DIAG. Проверьте версию прошивки.",
        }
        raise ValueError(errors.get(reply, missing[action]))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["ports", "flash", "update", "configure", "set", "wake", "status", "pair-info", "ap-info", "ap-start", "ap-close"])
    parser.add_argument("--port", help="Например /dev/ttyACM0 или COM3")
    parser.add_argument("--image", type=Path, help="Путь к объединённому образу для flash или образу приложения для update")
    fields = parser.add_argument_group("Поля для команды set")
    fields.add_argument("--wifi-ssid", help="Имя сети Wi-Fi 2.4 ГГц")
    wifi = fields.add_mutually_exclusive_group()
    wifi.add_argument("--wifi-password", action="store_true", help="Запросить новый пароль Wi-Fi")
    wifi.add_argument("--open-wifi", action="store_true", help="Очистить пароль Wi-Fi")
    fields.add_argument("--mac", help="MAC проводного адаптера ПК")
    fields.add_argument("--broker-host", help="DNS-имя брокера, пустое значение включает USB-режим")
    fields.add_argument("--broker-port", type=int, help="TLS-порт MQTT")
    fields.add_argument("--device-id", help="ID устройства")
    fields.add_argument("--mqtt-user", help="Имя MQTT-пользователя платы")
    fields.add_argument("--mqtt-password", action="store_true", help="Запросить новый пароль MQTT")
    args = parser.parse_args()
    if args.action != "set" and any(getattr(args, name) is not None and getattr(args, name) is not False
                                    for name in ("wifi_ssid", "wifi_password", "open_wifi", "mac",
                                                 "broker_host", "broker_port", "device_id", "mqtt_user",
                                                 "mqtt_password")):
        parser.error("Флаги изменения полей доступны для команды set")
    import serial
    from serial.tools import list_ports

    ports = sorted(list_ports.comports())
    if args.action == "ports":
        for entry in ports:
            print(f"{entry.device}  {entry.description}")
        if not ports:
            print("Последовательные порты не найдены")
        return

    port = choose_port(args.port, ports)
    if args.action == "update":
        update_firmware(port, args.image or DEFAULT_UPDATE)
        return
    if args.action == "flash":
        image = args.image or DEFAULT_INSTALL
        if not image.is_file():
            raise ValueError(f"Нет образа {image}. Укажите --image для готового объединённого образа.")
        print(f"Прошивка перезапишет flash ESP32-C3 на {port}. Настройки потребуется ввести снова.")
        if input("Введите FLASH для продолжения: ").strip() != "FLASH":
            return
        subprocess.run([sys.executable, "-m", "esptool", "--chip", "esp32c3", "--port", port,
                        "write-flash", "0x0", str(image)], check=True)
        try:
            with serial.Serial(port, baudrate=115200, timeout=0.25, write_timeout=3) as usb:
                exchange(usb, "pair-info", b"PAIR INFO")
        except (ValueError, serial.SerialException) as exc:
            print(f"Прошивка записана. {exc}", file=sys.stderr)
            print("Для Wakectl с настройкой по Wi-Fi используйте pair-info после загрузки платы.", file=sys.stderr)
        return

    if args.action == "configure":
        command = settings()
    elif args.action == "set":
        command = partial_settings(args)
    else:
        command = {"wake": b"WAKE", "status": b"DIAG",
                   "pair-info": b"PAIR INFO", "ap-info": b"AP INFO", "ap-start": b"AP START", "ap-close": b"AP CLOSE"}[args.action]
    try:
        with serial.Serial(port, baudrate=115200, timeout=0.25, write_timeout=3) as usb:
            exchange(usb, args.action, command)
    except serial.SerialException as exc:
        raise ValueError(f"Ошибка USB на {port}. Проверьте права доступа и закройте Serial Monitor.") from exc


if __name__ == "__main__":
    try:
        main()
    except ModuleNotFoundError as e:
        sys.exit(f"Нет модуля {e.name}. Установите esptool и pyserial в Python-окружение.")
    except (ValueError, OSError, subprocess.CalledProcessError) as e:
        sys.exit(str(e))
    except (KeyboardInterrupt, EOFError):
        sys.exit("Операция отменена")
