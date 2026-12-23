using System.Diagnostics;
using System.Globalization;
using HostAgent.Core.Monitoring.Disks;
using HostAgent.Core.Monitoring.Disks.Components;

namespace HostAgent.Linux.Monitoring.Disks;

public sealed class LinuxDiskMonitor : IDiskMonitor
{
    private const string StatisticsPath = "/proc/diskstats";
    private const string BlockDevicesPath = "/sys/block";
    private const string MountInfoPath = "/proc/self/mountinfo";
    // Disk counters use 512-byte sectors regardless of the device's sector size.
    private const int BytesPerSector = 512;
    private static readonly TimeSpan SampleInterval = TimeSpan.FromMilliseconds(500);

    public async Task<DiskMetrics> GetMetricsAsync(CancellationToken cancellationToken)
    {
        var firstSampleTime = Stopwatch.GetTimestamp();
        var firstLines = await File.ReadAllLinesAsync(StatisticsPath, cancellationToken);

        await Task.Delay(SampleInterval, cancellationToken);

        var elapsed = Stopwatch.GetElapsedTime(firstSampleTime);
        var secondLines = await File.ReadAllLinesAsync(StatisticsPath, cancellationToken);
        var timestamp = DateTimeOffset.UtcNow;

        cancellationToken.ThrowIfCancellationRequested();
        var blockDevices = GetBlockDeviceNames();
        var first = ParseSnapshot(firstLines, blockDevices, cancellationToken);
        var second = ParseSnapshot(secondLines, blockDevices, cancellationToken);
        var drives = new List<DriveMetrics>(second.Count);

        foreach (var (device, current) in second.OrderBy(entry => entry.Key.Name, StringComparer.Ordinal))
        {
            cancellationToken.ThrowIfCancellationRequested();
            DiskCounters? previous = first.TryGetValue(device, out var counters) ? counters : null;
            var activeFraction = CalculateRate(
                previous?.ActiveMilliseconds, current.ActiveMilliseconds, elapsed.TotalMilliseconds);
            double? utilizationPercent = activeFraction is double fraction
                ? Math.Min(100.0, fraction * 100.0)
                : null;

            drives.Add(new DriveMetrics(
                DeviceId: device.Name,
                ReadBytesPerSecond: CalculateRate(previous?.SectorsRead, current.SectorsRead, elapsed.TotalSeconds)
                    * BytesPerSector,
                WriteBytesPerSecond: CalculateRate(previous?.SectorsWritten, current.SectorsWritten, elapsed.TotalSeconds)
                    * BytesPerSector,
                ReadOperationsPerSecond: CalculateRate(previous?.ReadsCompleted, current.ReadsCompleted, elapsed.TotalSeconds),
                WriteOperationsPerSecond: CalculateRate(previous?.WritesCompleted, current.WritesCompleted, elapsed.TotalSeconds),
                UtilizationPercent: utilizationPercent));
        }

        var volumes = await ReadVolumesAsync(cancellationToken);
        return new DiskMetrics(timestamp, drives, volumes);
    }

    private static HashSet<string> GetBlockDeviceNames()
    {
        try
        {
            return Directory.GetDirectories(BlockDevicesPath)
                .Select(path => Path.GetFileName(path))
                .ToHashSet(StringComparer.Ordinal);
        }
        catch (DirectoryNotFoundException)
        {
            return new HashSet<string>(StringComparer.Ordinal);
        }
    }

    private static Dictionary<BlockDevice, DiskCounters> ParseSnapshot(
        string[] lines, HashSet<string> blockDevices, CancellationToken cancellationToken)
    {
        var snapshot = new Dictionary<BlockDevice, DiskCounters>();

        foreach (var line in lines)
        {
            cancellationToken.ThrowIfCancellationRequested();
            var fields = line.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries);
            if (fields.Length < 13 || !blockDevices.Contains(fields[2]))
                continue;

            ulong? ReadCounter(int column) =>
                ulong.TryParse(fields[column], NumberStyles.None, CultureInfo.InvariantCulture, out var value)
                    ? value
                    : null;

            var device = new BlockDevice(fields[0], fields[1], fields[2]);
            snapshot[device] = new DiskCounters(
                ReadsCompleted: ReadCounter(3),
                SectorsRead: ReadCounter(5),
                WritesCompleted: ReadCounter(7),
                SectorsWritten: ReadCounter(9),
                ActiveMilliseconds: ReadCounter(12));
        }

        return snapshot;
    }

    private static double? CalculateRate(ulong? previous, ulong? current, double elapsed)
    {
        if (previous is not ulong before || current is not ulong after || after < before || elapsed <= 0)
            return null;

        return (after - before) / elapsed;
    }

    private static async Task<IReadOnlyList<VolumeMetrics>> ReadVolumesAsync(CancellationToken cancellationToken)
    {
        var lines = await File.ReadAllLinesAsync(MountInfoPath, cancellationToken);
        var mounts = ParseMounts(lines, cancellationToken);
        var volumes = new List<VolumeMetrics>();
        var reportedDevices = new HashSet<string>(StringComparer.Ordinal);

        // Prefer a whole-filesystem mount over a bind mount of one of its directories.
        foreach (var mount in mounts.OrderBy(mount => mount.Root != "/")
                     .ThenBy(mount => mount.MountPoint.Length)
                     .ThenBy(mount => mount.MountPoint, StringComparer.Ordinal))
        {
            cancellationToken.ThrowIfCancellationRequested();
            if (reportedDevices.Contains(mount.DeviceNumber))
                continue;

            try
            {
                var drive = new DriveInfo(mount.MountPoint);
                var totalBytes = drive.TotalSize;
                // Reserved blocks count as free even when the agent cannot use them.
                var freeBytes = drive.TotalFreeSpace;
                var availableBytes = drive.AvailableFreeSpace;
                if (totalBytes <= 0 || freeBytes < 0 || freeBytes > totalBytes ||
                    availableBytes < 0 || availableBytes > totalBytes)
                    continue;

                volumes.Add(new VolumeMetrics(
                    Name: mount.Source,
                    MountPoint: mount.MountPoint,
                    FileSystem: mount.FileSystem,
                    TotalBytes: totalBytes,
                    UsedBytes: totalBytes - freeBytes,
                    AvailableBytes: availableBytes));
                reportedDevices.Add(mount.DeviceNumber);
            }
            catch (IOException)
            {
                // A volume can become unavailable between enumeration and reading its capacity.
            }
            catch (UnauthorizedAccessException)
            {
                // Keep reporting other mounts if this one denies access.
            }
        }

        return volumes;
    }

    private static IEnumerable<Mount> ParseMounts(string[] lines, CancellationToken cancellationToken)
    {
        foreach (var line in lines)
        {
            cancellationToken.ThrowIfCancellationRequested();
            var fields = line.Split(' ', StringSplitOptions.RemoveEmptyEntries);
            if (fields.Length < 10)
                continue;

            var separator = Array.IndexOf(fields, "-", 6);
            if (separator < 0 || separator + 3 >= fields.Length)
                continue;

            var fileSystem = fields[separator + 1];
            var source = DecodeMountPath(fields[separator + 2]);
            var mountPoint = DecodeMountPath(fields[4]);
            var isLocalVolume = source.StartsWith("/dev/", StringComparison.Ordinal) || fileSystem == "zfs";
            var isOverlayRoot = fileSystem == "overlay" && mountPoint == "/";
            if (!isLocalVolume && !isOverlayRoot)
                continue;

            yield return new Mount(fields[2], DecodeMountPath(fields[3]), mountPoint, fileSystem, source);
        }
    }

    // Decode backslashes last so a literal escape sequence in a path stays intact.
    private static string DecodeMountPath(string path) =>
        path.Replace(@"\040", " ", StringComparison.Ordinal)
            .Replace(@"\011", "\t", StringComparison.Ordinal)
            .Replace(@"\012", "\n", StringComparison.Ordinal)
            .Replace(@"\134", "\\", StringComparison.Ordinal);

    private readonly record struct BlockDevice(string Major, string Minor, string Name);

    private readonly record struct Mount(
        string DeviceNumber, string Root, string MountPoint, string FileSystem, string Source);

    private readonly record struct DiskCounters(
        ulong? ReadsCompleted,
        ulong? SectorsRead,
        ulong? WritesCompleted,
        ulong? SectorsWritten,
        ulong? ActiveMilliseconds);
}
