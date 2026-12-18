namespace HostAgent.Core.Monitoring.Gpu;

public interface IGpuMonitor
{
    Task<IReadOnlyList<GpuMetrics>> GetMetricsAsync(CancellationToken cancellationToken);
}
