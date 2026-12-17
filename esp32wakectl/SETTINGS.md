# Wakectl setup

[Project README](../README.md)

## Requirements

- ESP32-C3 board with 4 MB of flash and a USB data cable.
- Android with the Wakectl app installed.
- A 2.4 GHz Wi-Fi network. Connect the target PC by Ethernet to the same LAN.
- An MQTT 3.1.1 broker with TLS, QoS 1, and an endpoint that both clients can reach. Use the broker's DNS hostname and TLS port.

Enable Wake-on-LAN for the wired adapter. Use the MAC address of that adapter.

## Configure the broker

Create separate credentials for the ESP32 and Android. Use the same Device ID in both clients. Replace `<device>` in the topic names with that ID.

| Topic | Publish | Subscribe |
| --- | --- | --- |
| `wakectl/<device>/wake` | Android | ESP32 |
| `wakectl/<device>/ack` | ESP32 | Android |
| `wakectl/<device>/status` | ESP32 | Android |

Use QoS 1 for these topics. Allow retained status and the ESP32 Last Will. Restrict command publications to the Android credentials. Both clients validate the broker certificate against its hostname.

## Install the ESP32 firmware

Run from the repository root.

```sh
cd esp32wakectl
python -m venv .venv
. .venv/bin/activate
python -m pip install esptool pyserial
python flash.py ports
```

| File in `build/` | Use |
| --- | --- |
| `firmware.install.bin` | Full installation. Overwrites flash, including saved configuration. |
| `firmware.update.bin` | Application-only update. Preserves NVS on a board with the matching partition layout. |
| `firmware.update.partitions.bin` | Partition table used by `flash.py update` to validate the board before writing. Keep it alongside `firmware.update.bin`. |

### Full installation

For a new board, run `flash` and enter `FLASH` when prompted. The command writes `build/firmware.install.bin` at `0x0`. Record the pairing code printed after installation.

```sh
python flash.py flash --port /dev/ttyACM0
```

### Application-only update

The `update` command compares the board's partition table with `build/firmware.update.partitions.bin`. If they match, it writes `build/firmware.update.bin` at `0x10000` and preserves NVS.

```sh
python flash.py update --port /dev/ttyACM0
python flash.py pair-info --port /dev/ttyACM0
```

Use the serial port reported by `ports`. If the bootloader does not respond, hold BOOT, reset the board, then release BOOT and retry.

### Build from source

Install Arduino CLI and Arduino ESP32 core 3.3.11. Run from `esp32wakectl`.

```sh
output=$(mktemp -d)
arduino-cli compile -b esp32:esp32:esp32c3:CDCOnBoot=cdc,PartitionScheme=no_fs \
  --output-dir "$output" firmware &&
  mkdir -p build &&
  cp "$output/firmware.ino.merged.bin" build/firmware.install.bin &&
  cp "$output/firmware.ino.bin" build/firmware.update.bin &&
  cp "$output/firmware.ino.partitions.bin" build/firmware.update.partitions.bin
```

## Configure the ESP32

1. In Wakectl, open the controller in **Settings → Controllers** and select **Setup via Wi-Fi**. Hold BOOT on the running board for two seconds.
2. Enter the 64-character pairing code if prompted, then start the scan and grant the requested Android permissions. Wakectl saves the code for this controller after the first successful connection.
3. Select **Connect to ESP32** and approve the connection in Android.
4. Enter the home Wi-Fi credentials, the wired MAC address, the Device ID, and the ESP32 broker hostname and TLS port.
5. For username and password authentication, fill in both fields. For brokers that accept a token in the MQTT username field, select **Use token** and enter the ESP32 token. Wakectl sends the token as the username and omits the MQTT password.
6. Select **Save**. The ESP32 stores the configuration in NVS and restarts.

For PC status detection, enter the PC's LAN IPv4 address and the port of a TCP service that is reachable when the PC is on. The ESP32 also checks the wired adapter's MAC address. A failed check leaves PC status at `UNKNOWN`.

To configure over USB, run `python flash.py configure --port /dev/ttyACM0`. For token authentication, enter the token at the MQTT username prompt and leave the MQTT password empty.

## Configure Android

1. In **Settings → MQTT Brokers**, add the TLS endpoint and Android credentials. For a username-based token, enable **Use token**. Run **Test saved broker**.
2. In **Settings → Controllers**, create a controller, select its broker, and enter the ESP32 Device ID. Each Device ID must be unique on its broker. Run **Test saved controller** after configuring the ESP32.
3. In **Settings → Computers**, add a computer and select its controller. If you want ESP32 reachability checks, enter both the computer's LAN IPv4 address and an open TCP port. For a terminal or file access, use **Add profile** on the **SSH** or **SFTP** tab and select that computer.
4. Open **Setup via Wi-Fi** for the selected controller. Hold BOOT for two seconds, pair with the board, and enter or verify each computer's wired MAC under **Registered targets**. Enter the ESP32 broker credentials and save. This replaces the named targets on the board. Repeat after changing, moving, or deleting a target.

One controller supports up to eight named computers in addition to the migrated legacy target. Each computer's fixed ID is registered on its controller with its MAC address and optional LAN probe configuration. Update the firmware before registering named targets. The original controller continues to accept the legacy commands for the migrated computer. The original MAC and probe settings remain in NVS and are available through authenticated Wi-Fi setup. Legacy SSH endpoints are imported as connection profiles. Assign any unlinked profile to the corresponding computer before connecting.

## Verify status and Wake-on-LAN

In **Home**, select **Refresh** on a computer to check its controller and the configured PC endpoints. A verified SSH connection or a matching TCP/ARP probe reports **ONLINE**. A failed or expired check reports **UNKNOWN**. **MAGIC PACKET SENT** confirms UDP submission. The app does not send periodic status probes.

Test multiple targets by refreshing two computers assigned to the same controller. Verify that only the reachable target becomes **ONLINE**, then use **Turn on** for one computer and check which host wakes. If using multiple brokers, add a controller to each broker and repeat both operations independently.

For USB diagnostics, run from `esp32wakectl`:

```sh
python flash.py status --port /dev/ttyACM0
```

| Indicator | Expected value |
| --- | --- |
| `config` | `ok` |
| `wifi` | `3` |
| `clock` | `ok` |
| `mqtt` | `ready` for MQTT mode |
| `subscriptions` | At least one successful MQTT subscription |
| `probes` | Increases after a successful controller probe |
| `wake` | Increases when the board accepts a Wake command |

For an end-to-end test, leave the ESP32 powered, shut down the PC, and select **Turn on** from Android. `MAGIC PACKET SENT` confirms submission to the ESP32 network stack. Verify that the PC starts separately.

For a USB-only Wake test, use `python flash.py wake --port /dev/ttyACM0`. Keep the ESP32 powered from a host other than the PC under test when that PC is off.
