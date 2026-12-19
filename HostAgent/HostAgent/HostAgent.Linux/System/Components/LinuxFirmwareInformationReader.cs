using System.Globalization;
using HostAgent.Core.System.Components;
using HostAgent.Linux.Utils;

namespace HostAgent.Linux.System.Components;

public class LinuxFirmwareInformationReader
{
    const string DmiPath = "/sys/class/dmi/id";
    private const string EfiPath = "/sys/firmware/efi";
    
    public async Task<FirmwareInformation?> GetFirmwareInformationAsync(CancellationToken cancellationToken)
    {
        var biosManufacturer = await LinuxFiles.ReadOptionalTextAsync(Path.Combine(DmiPath, "bios_vendor"), cancellationToken);
        var biosReleaseDate = await LinuxFiles.ReadOptionalTextAsync(Path.Combine(DmiPath, "bios_date"), cancellationToken);
        var biosVersion = await LinuxFiles.ReadOptionalTextAsync(Path.Combine(DmiPath, "bios_version"), cancellationToken);
        cancellationToken.ThrowIfCancellationRequested();
        DateOnly? releaseDate = DateOnly.TryParseExact(biosReleaseDate, "MM/dd/yyyy",
            CultureInfo.InvariantCulture, DateTimeStyles.None, out var date) ? date : null;

        string? bootMode = null;
        if (Directory.Exists(EfiPath))
        {
            bootMode = "UEFI";
        }

        if (biosManufacturer is null && releaseDate is null && biosVersion is null && bootMode is null)
            return null;

        return new FirmwareInformation(
            Manufacturer: biosManufacturer,
            ReleaseDate: releaseDate,
            Version: biosVersion,
            BootMode: bootMode);

    }
}
