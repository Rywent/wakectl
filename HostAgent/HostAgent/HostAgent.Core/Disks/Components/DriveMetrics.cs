namespace HostAgent.Core.Disks.Components;

public record DriveMetrics(
    string DeviceId,
    double? ReadBytesPerSecond,
    double? WriteBytesPerSecond,
    double? ReadOperationsPerSecond,
    double? WriteOperationsPerSecond,
    double? UtilizationPercent);
