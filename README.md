<h1 align="center">
  <img src="docs/assets/wakectl-logo.svg" alt="Wakectl" width="320" />
</h1>

<p align="center">Remote power management &amp; system access</p>

<p align="center">
  <img src="https://img.shields.io/badge/Kotlin-Android-99684d?style=flat-square&amp;labelColor=15191c" alt="Kotlin for Android" />
  <img src="https://img.shields.io/badge/Jetpack-Compose-99684d?style=flat-square&amp;labelColor=15191c" alt="Jetpack Compose" />
  <img src="https://img.shields.io/badge/ESP32-C3-99684d?style=flat-square&amp;labelColor=15191c" alt="ESP32-C3" />
</p>

<p align="center">
  <a href="docs/deployment/README.md"><strong>Get started</strong></a>
  &nbsp;·&nbsp;
  <a href="esp32wakectl/SETTINGS.md">Configuration</a>
  &nbsp;·&nbsp;
  <a href="#screenshots">Screenshots</a>
  &nbsp;·&nbsp;
  <a href="docs/README.md">Documentation</a>
</p>

---

Wakectl wakes computers through an ESP32-C3 on the local network. The Android
app sends wake requests through a configurable MQTT broker over TLS. After the
computer starts, the app can open an SSH terminal, transfer files over SFTP or
send shutdown, reboot and suspend commands over SSH.

## Features

- Wake-on-LAN for multiple computers from a single controller.
- Multiple controllers and MQTT brokers in one Android installation.
- Independent SSH and SFTP profiles linked to saved computers.
- On-demand controller and computer reachability checks.
- Wi-Fi provisioning for controller credentials and registered targets.
- Connection tests and a local event log with filters.

## Screenshots

Select any screenshot to open it at full size.

### Host management

<p>
  <a href="wakectlAndroidApp/imgs/hosts.png"><img src="wakectlAndroidApp/imgs/hosts.png" width="180" alt="Computer list with status and connection indicators" /></a>
  <a href="wakectlAndroidApp/imgs/host-control.png"><img src="wakectlAndroidApp/imgs/host-control.png" width="180" alt="Computer details with power controls and connection status" /></a>
</p>

### SSH and SFTP

<p>
  <a href="wakectlAndroidApp/imgs/ssh-select-profile.png"><img src="wakectlAndroidApp/imgs/ssh-select-profile.png" width="180" alt="SSH connection profile list" /></a>
  <a href="wakectlAndroidApp/imgs/ssh-session.png"><img src="wakectlAndroidApp/imgs/ssh-session.png" width="180" alt="Interactive SSH terminal session" /></a>
  <a href="wakectlAndroidApp/imgs/sftp.png"><img src="wakectlAndroidApp/imgs/sftp.png" width="180" alt="SFTP file browser" /></a>
</p>

### Logs

<p>
  <a href="wakectlAndroidApp/imgs/logs.png"><img src="wakectlAndroidApp/imgs/logs.png" width="180" alt="Event log with device and event filters" /></a>
  <a href="wakectlAndroidApp/imgs/logs-history.png"><img src="wakectlAndroidApp/imgs/logs-history.png" width="180" alt="Event log history by date" /></a>
</p>

### Settings

<p>
  <a href="wakectlAndroidApp/imgs/settings.png"><img src="wakectlAndroidApp/imgs/settings.png" width="180" alt="Settings overview" /></a>
  <a href="wakectlAndroidApp/imgs/settingg-new-computer.png"><img src="wakectlAndroidApp/imgs/settingg-new-computer.png" width="180" alt="New computer form" /></a>
  <a href="wakectlAndroidApp/imgs/settings-new-controller.png"><img src="wakectlAndroidApp/imgs/settings-new-controller.png" width="180" alt="New controller form" /></a>
  <a href="wakectlAndroidApp/imgs/setings-new-broker.png"><img src="wakectlAndroidApp/imgs/setings-new-broker.png" width="180" alt="New MQTT broker form" /></a>
</p>

### Controller setup via Wi-Fi

<p>
  <a href="wakectlAndroidApp/imgs/settings-controller-via-wifi-part1.png"><img src="wakectlAndroidApp/imgs/settings-controller-via-wifi-part1.png" width="180" alt="Controller Wi-Fi setup, first screen" /></a>
  <a href="wakectlAndroidApp/imgs/settings-controller-via-wifi-part2.png"><img src="wakectlAndroidApp/imgs/settings-controller-via-wifi-part2.png" width="180" alt="Controller Wi-Fi setup, second screen" /></a>
</p>

## Get started

1. Enable Wake-on-LAN on the computer's wired adapter and keep the ESP32 powered
   when the computer is off.
2. Build and install the Android app and ESP32 firmware.
3. Add a broker, a controller and a computer in Android. Provision the board
   through **Setup via Wi-Fi** with its own broker credentials and the
   computer's wired MAC address.
4. Open the computer in **Home** and select **Turn on**.

See [deployment](docs/deployment/README.md) for the build and first-run steps.

## How it works

```mermaid
flowchart LR
    App["Wakectl for Android"] <-->|MQTT over TLS| Broker["MQTT broker"]
    Broker <-->|MQTT over TLS| Board["ESP32-C3"]
    Board -->|Wake-on-LAN| Computer["Computer"]
    App <-->|SSH / SFTP| Computer

    classDef default fill:#1e2428,stroke:#b88869,color:#d7dad8;
```

A wake acknowledgement shows that the ESP32 submitted the magic packet to its
network stack. Once the computer starts, use **Refresh** to check reachability.
See [architecture](docs/architecture/README.md) for the two connection paths.

## Documentation

| Guide | Contents |
| --- | --- |
| [Deployment](docs/deployment/README.md) | Build and install Android, prepare the board and run local tests. |
| [Configuration](esp32wakectl/SETTINGS.md) | Broker ACLs, ESP32 flashing, pairing and target registration. |
| [Usage](docs/usage/README.md) | Host status, SSH, SFTP, settings and troubleshooting. |
| [Architecture](docs/architecture/README.md) | Catalog, wake delivery, connection checks and data storage. |

## Project structure

| Directory | Responsibility |
| --- | --- |
| [`wakectlAndroidApp/`](wakectlAndroidApp/) | Kotlin Android app with Jetpack Compose, Hilt and JVM tests. |
| [`esp32wakectl/firmware/`](esp32wakectl/firmware/) | ESP32-C3 firmware for wake delivery, LAN checks and Wi-Fi provisioning. |
| [`esp32wakectl/flash.py`](esp32wakectl/flash.py) | USB flashing, configuration and diagnostics. |
| [`esp32wakectl/tests/`](esp32wakectl/tests/) | Host-side tests for the flash tool and firmware wake protocol. |
