using HostAgent.Core.Monitoring.Disks.Components;

namespace HostAgent.Core.Monitoring.Disks;

public record DiskMetrics(
    DateTimeOffset Timestamp,
    IReadOnlyList<DriveMetrics> Drives,
    IReadOnlyList<VolumeMetrics> Volumes);