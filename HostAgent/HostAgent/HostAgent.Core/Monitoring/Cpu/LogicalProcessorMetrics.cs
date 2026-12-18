namespace HostAgent.Core.Monitoring.Cpu;

public record LogicalProcessorMetrics(
    int Index,
    double UsagePercent,
    long? CurrentFrequencyHz);
