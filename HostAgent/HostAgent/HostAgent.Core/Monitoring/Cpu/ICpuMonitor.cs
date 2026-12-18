namespace HostAgent.Core.Monitoring.Cpu;

public interface ICpuMonitor
{
    Task<CpuMetrics> GetMetricsAsync(CancellationToken cancellationToken);
}
