# Configuration

[Documentation](../docs/README.md)

Configure a broker, register the controller in Android and provision the ESP32.
The board needs 2.4 GHz Wi-Fi and must share the LAN with the computer's wired
adapter. Enable Wake-on-LAN for that adapter and keep the board powered when the
computer is off. See [deployment](../docs/deployment/README.md) for prerequisites.

## Configure the broker

Use an MQTT 3.1.1 endpoint over TLS. Use the broker's DNS hostname and TLS
port in both clients. Create separate credentials for Android and the
ESP32. Replace `<device>` with the controller's Device ID.

| Topic | Publish | Subscribe |
| --- | --- | --- |
| `wakectl/<device>/wake` | Android | ESP32 |
| `wakectl/<device>/ack` | ESP32 | Android |
| `wakectl/<device>/status` | ESP32 | Android |

Use QoS 1. Allow retained status and the board's Last Will. Scope the broker
permissions to the controller's topics. Both clients validate the broker
certificate against its hostname.

## Install the ESP32 firmware

Run from the repository root. The serial port in the later examples is the
Linux example `/dev/ttyACM0`. Use the port listed for your board.

```sh
cd esp32wakectl
python3 -m venv .venv
. .venv/bin/activate
python -m pip install esptool pyserial
python flash.py ports
```

| File in `build/` | Use |
| --- | --- |
| `firmware.install.bin` | Full image. Overwrites flash, including saved configuration. |
| `firmware.update.bin` | Application image for an existing board with a matching partition layout. |
| `firmware.update.partitions.bin` | Partition table used to verify the board before updating. Keep it alongside the application image. |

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

### Full installation

Run `flash` and enter `FLASH` when prompted. The command writes the full image
at `0x0`. Record the pairing code printed after installation. If the board
doesn't return it after flashing, wait for the firmware to boot and run
`pair-info`.

```sh
python flash.py flash --port /dev/ttyACM0
python flash.py pair-info --port /dev/ttyACM0
```

### Application-only update

The update compares the board's partition table with the table shipped alongside
the application image. If they match, it writes the image at `0x10000` and
preserves the configuration in NVS.

```sh
python flash.py update --port /dev/ttyACM0
```

If the bootloader does not respond, hold BOOT, reset the board, then release
BOOT and retry.

## Configure Android

Save the entries in this order.

| Settings section | Fields |
| --- | --- |
| **MQTT Brokers** | Name, hostname, TLS port and Android credentials. Select **Use token** if the broker expects a token as the MQTT username. Run **Test saved broker**. |
| **Controllers** | Name, Device topic ID and broker. Device IDs must be unique on their broker. |
| **Computers** | Name and wake controller. Enter both **Local IPv4 address** and **TCP port** for a LAN probe, or leave both empty. |

### Pair and provision the board

1. Open the saved controller in **Settings → Controllers** and select **Setup
   via Wi-Fi**. Hold BOOT on the running ESP32 for two seconds.
2. Enter the 64-character pairing code from `flash.py flash` or `pair-info` if
   prompted. Start the scan, grant any requested Android permissions and select
   **Connect to ESP32**. Wakectl saves the pairing code after the first
   successful connection and uses it automatically on later visits.
3. Enter the home Wi-Fi credentials. Under **Registered targets**, enter the
   wired MAC of each assigned computer. The app copies the optional LAN probe
   address and port from each computer's settings.
4. Enter the broker hostname, TLS port, matching Device ID and credentials for
   the **ESP32**. Use **Use token** when the broker accepts the token as the
   MQTT username. The firmware connects without a password in token mode.
5. Select **Save**. The ESP32 stores the configuration in NVS and restarts.
   Run **Test saved controller** after it reconnects.

Saving replaces the controller's named targets. Repeat setup after changing
the target list, a MAC address or LAN probe settings. If you move a computer to
another controller, sync both boards. Current firmware supports up to eight
named computers per controller in addition to the migrated legacy target.

### Existing installations and USB configuration

Update older firmware before registering named targets. Legacy wake commands
and the legacy target's MAC and probe settings remain available after an
application-only update. Imported SSH endpoints appear as connection profiles.
Link any unassigned profile to its computer before connecting.

Use `python flash.py configure --port /dev/ttyACM0` for the controller's USB
configuration. When using token authentication, enter the token as the MQTT
username and leave the MQTT password empty. Use Wi-Fi setup to register named
targets.

## Verify status and Wake-on-LAN

In **Home**, open a computer and select **Refresh**. A verified SSH connection
or the controller's successful TCP probe with a matching wired MAC can show
**ONLINE**. A failed or expired check leaves the state at **UNKNOWN**.

With the computer off and the ESP32 powered, select **Turn on**. **MAGIC PACKET
SENT** confirms submission to the controller's network stack. Check that the
computer starts. If several computers share one controller, test each target
separately.

For USB diagnostics, run from `esp32wakectl`.

```sh
python flash.py status --port /dev/ttyACM0
```

| Indicator | Expected value |
| --- | --- |
| `config` | `ok` |
| `wifi` | `3` |
| `clock` | `ok` |
| `mqtt` | `ready` in MQTT mode |
| `subscriptions` | Increases after a successful MQTT subscription. |
| `probes` | Increases when the controller handles a probe request. |
| `wake` | Increases when the board accepts a wake command. |

For a USB-only Wake test, use `python flash.py wake --port /dev/ttyACM0` with
a configured legacy target.
