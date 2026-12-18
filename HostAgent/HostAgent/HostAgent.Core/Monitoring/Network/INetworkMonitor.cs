namespace HostAgent.Core.Monitoring.Network;

public interface INetworkMonitor
{
    Task<NetworkMetrics> GetMetricsAsync(CancellationToken cancellationToken);
}
