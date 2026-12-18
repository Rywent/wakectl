namespace HostAgent.Core.Monitoring.Memory;

public interface IMemoryMonitor
{
    Task<MemoryMetrics> GetMetricsAsync(CancellationToken cancellationToken);
}
