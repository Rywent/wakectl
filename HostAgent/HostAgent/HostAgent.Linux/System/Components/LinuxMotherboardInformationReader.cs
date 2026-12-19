using HostAgent.Core.System.Components;
using HostAgent.Linux.Utils;

namespace HostAgent.Linux.System.Components;

public class LinuxMotherboardInformationReader
{
    const string DmiPath = "/sys/class/dmi/id";

    public async Task<MotherboardInformation?> GetMotherboardInformationAsync(CancellationToken cancellationToken)
    {
        var boardVendor = await LinuxFiles.ReadOptionalTextAsync(Path.Combine(DmiPath, "board_vendor"), cancellationToken);
        var boardName = await LinuxFiles.ReadOptionalTextAsync(Path.Combine(DmiPath, "board_name"), cancellationToken);
        var boardVersion = await LinuxFiles.ReadOptionalTextAsync(Path.Combine(DmiPath, "board_version"), cancellationToken);
        if (boardVendor is null && boardName is null && boardVersion is null)
            return null;

        return new MotherboardInformation(
            Manufacturer: boardVendor,
            Model: boardName,
            Version: boardVersion,
            Chipset: null);

    }
}
