using HostAgent.Core.Monitoring.Network.Components;

namespace HostAgent.Core.Monitoring.Network;

public record NetworkMetrics(
    DateTimeOffset Timestamp,
    IReadOnlyList<NetworkInterfaceMetrics> Interfaces);
