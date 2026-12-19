using System.Runtime.InteropServices;
using HostAgent.Core.System.Components;
using HostAgent.Linux.Utils;

namespace HostAgent.Linux.System.Components;

public class LinuxOsInformationReader
{
    private const string DistributionPath = "/etc/os-release";
    private const string DefaultDistributionPath = "/usr/lib/os-release";
    private const string KernelVersionPath = "/proc/sys/kernel/osrelease";

    public async Task<OsInformation> GetOsInformationAsync(CancellationToken cancellationToken)
    {
        var release = await LinuxFiles.ReadOptionalTextAsync(DistributionPath, cancellationToken)
            ?? await LinuxFiles.ReadOptionalTextAsync(DefaultDistributionPath, cancellationToken);
        var lines = release?.Split('\n', StringSplitOptions.TrimEntries) ?? [];

        var distribution = GetValue(lines, "NAME=");
        var version = GetValue(lines, "VERSION_ID=");

        var kernelVersion = await LinuxFiles.ReadOptionalTextAsync(KernelVersionPath, cancellationToken);

        return new OsInformation(
            OperatingSystem: "Linux",
            Version: version,
            Distribution: distribution,
            KernelVersion: kernelVersion,
            OsArchitecture: RuntimeInformation.OSArchitecture.ToString());
    }

    private static string? GetValue(string[] lines, string prefix)
    {
        var line = lines.FirstOrDefault(
            line => line.StartsWith(prefix, StringComparison.Ordinal));

        return line?[prefix.Length..].Trim('"', '\'');
    }
}
