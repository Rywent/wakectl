# Architecture

[Documentation](../README.md)

## Device catalog

| Entity | Relationship |
| --- | --- |
| Broker | Stores the TLS endpoint and Android MQTT credentials. |
| Controller | References a broker and has a device topic ID unique on that broker. Firmware stores its own broker credentials. |
| Computer | Has a stable ID and can reference a wake controller. Its optional LAN probe uses the computer's local IPv4 address and TCP port. |
| SSH or SFTP profile | References a computer by ID and stores the username, address and port for direct access. |

Wi-Fi provisioning registers the named computer IDs, wired MAC addresses and
optional LAN probes on the controller. Saving replaces the board's named-target
list with the computers currently assigned to it in Android. A computer uses
its registered ID to select the target when sending a wake request.

## Wake delivery and status

Android and the controller establish separate TLS connections to the same MQTT
broker. Android checks the controller session before requesting Wake-on-LAN. The
controller uses the target's wired MAC to build the magic packet and sends the
result back through MQTT. See [broker configuration](../../esp32wakectl/SETTINGS.md#configure-the-broker)
for the topic permissions.

Controller availability and computer reachability are checked separately.
**Refresh** can check the selected computer over verified SSH or ask the
controller to run the configured LAN TCP and ARP probe. A recent successful
check can show **ONLINE**. An unsuccessful or expired check leaves the
computer at **UNKNOWN**.

## Direct access and local data

SSH and SFTP connect from Android to the address in the selected profile. SSH
also handles the operating-system power commands. The server fingerprint must
be verified before credentials are used. The Android app keeps saved SSH
credentials encrypted with an Android Keystore-backed key. The ESP32 stores its
own configuration in non-volatile storage.
