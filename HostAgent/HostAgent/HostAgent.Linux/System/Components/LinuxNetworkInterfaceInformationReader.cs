using System.Globalization;
using System.Net.NetworkInformation;
using HostAgent.Core.System.Components;

namespace HostAgent.Linux.System.Components;

public sealed class LinuxNetworkInterfaceInformationReader
{
    private const string NetworkDevicesPath = "/sys/class/net";
    private const long BitsPerMegabit = 1_000_000;

    public async Task<IReadOnlyList<NetworkInterfaceInformation>> GetNetworkInterfaceInformationAsync(
        CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();

        var interfaces = new List<NetworkInterfaceInformation>();
        foreach (var adapter in NetworkInterface.GetAllNetworkInterfaces())
        {
            cancellationToken.ThrowIfCancellationRequested();
            var name = adapter.Name;
            var devicePath = Path.Combine(NetworkDevicesPath, name);
            var mtu = await ReadPositiveIntAsync(Path.Combine(devicePath, "mtu"), cancellationToken);
            var speed = await ReadPositiveIntAsync(Path.Combine(devicePath, "speed"), cancellationToken);

            var macAddress = adapter.GetPhysicalAddress().GetAddressBytes();
            var ipAddresses = adapter.GetIPProperties().UnicastAddresses
                .Select(address => address.Address.ToString())
                .ToArray();

            interfaces.Add(new NetworkInterfaceInformation(
                InterfaceId: name,
                Name: name,
                InterfaceType: adapter.NetworkInterfaceType.ToString(),
                MacAddress: macAddress.Length == 0 ? null : BitConverter.ToString(macAddress).Replace('-', ':').ToLowerInvariant(),
                IpAddresses: ipAddresses,
                Mtu: mtu,
                LinkSpeedBitsPerSecond: speed * BitsPerMegabit));
        }

        return interfaces;
    }

    private static async Task<int?> ReadPositiveIntAsync(string path, CancellationToken cancellationToken)
    {
        try
        {
            var text = await File.ReadAllTextAsync(path, cancellationToken);
            if (int.TryParse(text.AsSpan().Trim(), NumberStyles.None, CultureInfo.InvariantCulture,
                    out var value) && value > 0)
                return value;
        }
        catch (Exception exception) when (exception is IOException or UnauthorizedAccessException)
        {
            // Some interfaces do not expose link speed.
        }

        return null;
    }
}
