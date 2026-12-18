namespace HostAgent.Core.Monitoring.Disks.Components;

public record VolumeMetrics(
    string Name,
    string MountPoint,
    string FileSystem,
    long TotalBytes,
    long UsedBytes,
    long AvailableBytes);