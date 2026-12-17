# Usage

[Documentation](../README.md)

## Power and connection checks

Open a computer in **Home** to see its power controls, connection status and logs.

| Action or result | Meaning |
| --- | --- |
| **Turn on** | Sends a Wake-on-LAN request through the selected controller. |
| **MAGIC PACKET SENT** | The controller submitted the packet. Verify that the computer started. |
| **Refresh** | Checks the configured controller and the computer's available connection paths. |
| **ONLINE** | A verified SSH connection or a recent successful LAN probe established reachability. |
| **UNKNOWN** | The app has no current evidence of reachability. |
| **Turn off**, **Reboot**, **Suspend** | Run `systemctl` over SSH on a Linux host using systemd. The SSH account needs permission for the chosen action. |

The LAN probe address must be reachable **from the ESP32**. The address in an
SSH or SFTP profile must be reachable **from Android**. They can differ when
Android connects over a VPN or uses a separate DNS name.

## SSH and SFTP

Open **SSH** or **SFTP** and select **Add profile**. Choose an existing computer,
enter the SSH username and address, and set the port if it differs from `22`.
Each tab uses its own profiles. The host power controls use an SSH profile.

Compare the displayed fingerprint with the server's fingerprint before trusting
it, and review any fingerprint change before connecting again. An SSH profile
opens an interactive terminal. An SFTP profile lets you browse and transfer
files using the permissions of the remote SSH account.

## Preferences and logs

| Location | Setting | Default |
| --- | --- | --- |
| **Settings → General** | Automatic SSH reconnect | Off |
| **Settings → Appearance** | Terminal font size, from 3 to 32 sp | 15 sp |
| **Settings → Appearance** | Light terminal palette | Off |

**Settings → Security** displays the app's fingerprint, credential storage, TLS
and pairing requirements. Controller availability checks run on demand.

Open **Logs** from a computer to start with that computer and its linked
controller selected. Use the main **Logs** tab to start without device filters.

## Troubleshooting

| Symptom | Check |
| --- | --- |
| Broker test fails | Check the TLS hostname and port, then verify the Android credentials. |
| Controller test fails | Check that the board is on Wi-Fi, that its Device ID matches Android and that its credentials have access to the configured MQTT topics. |
| Target missing | Open **Setup via Wi-Fi** for the selected controller and save the current target list. |
| Magic packet sent, computer still off | Check the wired MAC, Wake-on-LAN settings and Ethernet power while the computer is off. |
| Computer stays **UNKNOWN** | Check the configured SSH endpoint or verify that the ESP32 can reach the computer's local IPv4 address and TCP port. |
| SSH works but a power action fails | Check whether the account can run the relevant `systemctl` operation on the host. |

See [configuration](../../esp32wakectl/SETTINGS.md) for pairing and USB diagnostics.
