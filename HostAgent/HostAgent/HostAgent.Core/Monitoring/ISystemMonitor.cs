namespace HostAgent.Core.Monitoring;

public interface ISystemMonitor
{
    Task<SystemMetrics> GetMetricsAsync(CancellationToken cancellationToken);
}