using System.Globalization;
using HostAgent.Core.System.Components;
using HostAgent.Linux.Utils;


namespace HostAgent.Linux.System.Components;

public class LinuxHostInformationReader
{
    const string UpTimePath = "/proc/uptime";
    const string BootTimePath = "/proc/stat";
    const string ManufacturerPath = "/sys/class/dmi/id/sys_vendor";
    const string ModelPath = "/sys/class/dmi/id/product_name";
    
    public async Task<HostInformation> GetHostInformationAsync(CancellationToken cancellationToken)
    {
        string hostName = Environment.MachineName;
        
        // uptime
        var values = await File.ReadAllTextAsync(UpTimePath, cancellationToken);
        var parts = values.Split(' ', StringSplitOptions.RemoveEmptyEntries);

        if (parts.Length == 0 || !double.TryParse(parts[0], CultureInfo.InvariantCulture, out var uptimeSeconds))
        {
            throw new InvalidDataException("Invalid uptime in /proc/uptime.");
        }
        
        var uptime = TimeSpan.FromSeconds(uptimeSeconds);
        
        // boot time
        const string bootTimePrefix = "btime ";
        var statLines = await File.ReadAllLinesAsync(BootTimePath, cancellationToken);
        var bootTimeLine = statLines.FirstOrDefault(
            line => line.StartsWith(bootTimePrefix, StringComparison.Ordinal));

        DateTimeOffset? bootTime = null;
        if (bootTimeLine is not null &&
            long.TryParse(bootTimeLine[bootTimePrefix.Length..],
                CultureInfo.InvariantCulture, out var bootTimeSeconds))
        {
            bootTime = DateTimeOffset.FromUnixTimeSeconds(bootTimeSeconds);
        }
        
        // manufacturer, model, virtualizationType
        var manufacturer = await LinuxFiles.ReadOptionalTextAsync(ManufacturerPath, cancellationToken);
        var model = await LinuxFiles.ReadOptionalTextAsync(ModelPath, cancellationToken);
        var output = (await LinuxCommand.ReadOutputAsync("systemd-detect-virt", [], cancellationToken))?.Trim();
        var virtualizationType = string.IsNullOrEmpty(output) || output == "none" ? null : output;
        
        return new HostInformation(
            HostName: hostName,
            BootTime: bootTime,
            Uptime: uptime,
            Manufacturer: manufacturer,
            Model: model,
            VirtualizationType: virtualizationType);
    }

}
