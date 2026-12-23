using HostAgent.Core.System.Components;
using HostAgent.Linux.Utils;

namespace HostAgent.Linux.System.Components;

public class LinuxMotherboardInformationReader
{
    private const string DmiPath = "/sys/class/dmi/id";

    public async Task<MotherboardInformation?> GetMotherboardInformationAsync(CancellationToken cancellationToken) =>
        await GetMotherboardInformationAsync(await LinuxPci.ReadDevicesAsync(cancellationToken), cancellationToken);

    internal async Task<MotherboardInformation?> GetMotherboardInformationAsync(
        IReadOnlyDictionary<string, LinuxPciDevice> pciDevices, CancellationToken cancellationToken)
    {
        var boardVendor = await LinuxFiles.ReadOptionalTextAsync(Path.Combine(DmiPath, "board_vendor"), cancellationToken);
        var boardName = await LinuxFiles.ReadOptionalTextAsync(Path.Combine(DmiPath, "board_name"), cancellationToken);
        var boardVersion = await LinuxFiles.ReadOptionalTextAsync(Path.Combine(DmiPath, "board_version"), cancellationToken);
        var chipset = ReadChipset(pciDevices.Values);
        if (boardVendor is null && boardName is null && boardVersion is null && chipset is null)
            return null;

        return new MotherboardInformation(
            Manufacturer: boardVendor,
            Model: boardName,
            Version: boardVersion,
            Chipset: chipset);
    }

    private static string? ReadChipset(IEnumerable<LinuxPciDevice> devices)
    {
        string? bridgeName = null;
        string? chipsetName = null;

        foreach (var device in devices)
        {
            var vendor = device.VendorId switch
            {
                "8086" => "Intel",
                "1022" => "AMD",
                _ => null
            };
            if (vendor is null || device.Model is not { } model)
                continue;

            if (device.ClassId is "0601" or "0604" or "0106" or "0c03")
            {
                var nameEnd = model.IndexOf(" Chipset", StringComparison.OrdinalIgnoreCase);
                if (nameEnd > 0)
                {
                    var name = $"{vendor} {model[..(nameEnd + " Chipset".Length)]}";
                    if (device.ClassId == "0601")
                        return name;

                    chipsetName ??= name;
                }
            }

            if (device.ClassId == "0601")
            {
                var suffix = model.IndexOf(" LPC", StringComparison.OrdinalIgnoreCase);
                if (suffix < 0)
                    suffix = model.IndexOf(" eSPI", StringComparison.OrdinalIgnoreCase);
                if (suffix > 0)
                    bridgeName ??= $"{vendor} {model[..suffix]}";
            }
        }

        return chipsetName ?? bridgeName;
    }
}
