import struct
import sys
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from types import SimpleNamespace
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import flash


class FlashTests(unittest.TestCase):
    def setUp(self):
        self.config = dict(ssid="home", wifiPassword="password", host="mqtt.example.org",
                           device="home-pc", user="esp", password="secret", port=8883,
                           mac="12:34:56:78:9A:BC")

    def test_valid_config_and_usb_mode(self):
        flash.validate(self.config)
        flash.validate(self.config | {"password": ""})
        flash.validate(self.config | {"host": "", "wifiPassword": ""})

    def test_invalid_config(self):
        for key, value in [("port", 65536), ("mac", "ff:ff:ff:ff:ff:ff"), ("device", "pc/#"),
                           ("host", "mqtt://example.org"), ("ssid", "⚙" * 15),
                           ("user", ""), ("password", "bad\0secret"), ("wifiPassword", "short")]:
            with self.subTest(field=key), self.assertRaises(ValueError):
                flash.validate(self.config | {key: value})

    def test_port_prefers_esp_usb_and_rejects_ambiguity(self):
        usb = SimpleNamespace(vid=0x303A, pid=0x1001, device="/dev/ttyACM0")
        other = SimpleNamespace(vid=1, pid=2, device="/dev/ttyUSB0")
        self.assertEqual(flash.choose_port(None, [other, usb]), usb.device)
        self.assertEqual(flash.choose_port("COM3", []), "COM3")
        with self.assertRaises(ValueError):
            flash.choose_port(None, [usb, usb])

    def test_long_config_is_sent_as_one_line_in_small_writes(self):
        usb = Mock()
        command = b"CONFIG " + b"x" * 300
        with patch.object(flash.time, "sleep"):
            flash.send_config(usb, command)
        chunks = [call.args[0] for call in usb.write.call_args_list]
        self.assertTrue(all(0 < len(chunk) <= 32 for chunk in chunks))
        self.assertEqual(b"".join(chunks), command + b"\n")

    def test_usb_reply_can_arrive_in_multiple_reads(self):
        usb = Mock()
        usb.readline.side_effect = [b"boot message\r\n", b"CON", b"", b"FIG OK\r\n"]
        self.assertEqual(flash.expect(usb, b"CONFIG ", 1), b"CONFIG OK")

    def test_setup_credentials_from_usb(self):
        key = b"ABCDEFGHJKLMNP2345"
        self.assertEqual(flash.parse_ap_info(b"AP INFO Wakectl-123ABC " + key),
                         ("Wakectl-123ABC", key.decode()))
        name = b"Wakectl-00112233445566778899aabb"
        self.assertEqual(flash.parse_ap_info(b"AP INFO " + name + b" ABCDEFGH"),
                         (name.decode(), "ABCDEFGH"))
        for reply in (b"AP UNAVAILABLE", b"AP INFO unrelated " + key, b"AP INFO Wakectl-123ABC short"):
            with self.subTest(reply=reply), self.assertRaises(ValueError):
                flash.parse_ap_info(reply)

    def test_update_writes_app_only_if_partition_table_matches(self):
        layout = struct.pack("<HBBLL16sL", 0x50AA, 0, 16, 0x10000, 0x1F0000, b"app0", 0)
        with TemporaryDirectory() as work:
            app = Path(work) / "firmware.update.bin"
            app.write_bytes(b"app")
            app.with_name("firmware.update.partitions.bin").write_bytes(layout)

            def read_table(args, *, check):
                if "read-flash" in args:
                    Path(args[-1]).write_bytes(current)

            current = layout.ljust(0x1000, b"\xff")
            with patch.object(flash.subprocess, "run", side_effect=read_table) as run, patch("builtins.print"):
                flash.update_firmware("/dev/ttyACM0", app)
                self.assertEqual(run.call_args.args[0][-3:], ["write-flash", "0x10000", str(app)])

            current = bytes(0x1000)
            with patch.object(flash.subprocess, "run", side_effect=read_table) as run:
                with self.assertRaises(ValueError):
                    flash.update_firmware("/dev/ttyACM0", app)
                run.assert_called_once()

    def test_patch_only_sends_selected_fields(self):
        args = SimpleNamespace(wifi_ssid="Home14", wifi_password=True, open_wifi=False,
                               mac=None, broker_host=None, broker_port=None, device_id=None,
                               mqtt_user=None, mqtt_password=False)
        with patch.object(flash.getpass, "getpass", return_value="new wifi password"):
            self.assertEqual(flash.partial_settings(args),
                             b'PATCH {"ssid":"Home14","wifiPassword":"new wifi password"}')
        args.wifi_ssid = None
        args.wifi_password = False
        with self.assertRaises(ValueError):
            flash.partial_settings(args)
        args.open_wifi = True
        self.assertEqual(flash.partial_settings(args), b'PATCH {"wifiPassword":""}')
        args.open_wifi = False
        args.mqtt_password = True
        with patch.object(flash.getpass, "getpass", return_value=""):
            self.assertEqual(flash.partial_settings(args), b'PATCH {"password":""}')


if __name__ == "__main__":
    unittest.main()
