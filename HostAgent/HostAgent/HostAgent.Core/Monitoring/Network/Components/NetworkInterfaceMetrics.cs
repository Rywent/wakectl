namespace HostAgent.Core.Monitoring.Network.Components;

public record NetworkInterfaceMetrics(
    string InterfaceId,
    double? ReceivedBytesPerSecond,
    double? SentBytesPerSecond,
    long? TotalReceivedBytes,
    long? TotalSentBytes,
    long? ReceivedPackets,
    long? SentPackets,
    long? ReceivedErrors,
    long? SentErrors,
    long? ReceivedDroppedPackets,
    long? SentDroppedPackets,
    bool? IsVirtual = null);
