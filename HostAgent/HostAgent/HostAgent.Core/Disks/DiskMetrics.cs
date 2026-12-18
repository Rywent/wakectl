using HostAgent.Core.Disks.Components;

namespace HostAgent.Core.Disks;

public record DiskMetrics(
    DateTimeOffset Timestamp,
    IReadOnlyList<DriveMetrics> Drives,
    IReadOnlyList<VolumeMetrics> Volumes);