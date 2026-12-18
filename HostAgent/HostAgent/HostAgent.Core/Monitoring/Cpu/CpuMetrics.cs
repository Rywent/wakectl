namespace HostAgent.Core.Monitoring.Cpu;

public record CpuMetrics(
    DateTimeOffset Timestamp,
    double UsagePercent,
    long? CurrentFrequencyHz,
    IReadOnlyList<LogicalProcessorMetrics> LogicalProcessors);
