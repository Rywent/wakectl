namespace HostAgent.Core.Monitoring.Disks;

public interface IDiskMonitor
{
    Task<DiskMetrics> GetMetricsAsync(CancellationToken cancellationToken);
}