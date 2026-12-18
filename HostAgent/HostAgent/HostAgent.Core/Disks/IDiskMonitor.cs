namespace HostAgent.Core.Disks;

public interface IDiskMonitor
{
    Task<DiskMetrics> GetMetricsAsync(CancellationToken cancellationToken);
}