namespace HostAgent.Core.Monitoring.Temperatures;

public interface ITemperatureMonitor
{
    Task<IReadOnlyList<TemperatureMetrics>> GetMetricsAsync(CancellationToken cancellationToken);
}
