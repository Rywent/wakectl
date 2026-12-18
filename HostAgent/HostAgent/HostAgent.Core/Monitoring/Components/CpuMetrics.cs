using HostAgent.Core.System.Components;

namespace HostAgent.Core.Monitoring.Components;

public record CpuMetrics(
    double UsagePercent,
    long? CurrentFrequencyHz,
    IReadOnlyList<LogicalProcessorMetrics> LogicalProcessors);

public record LogicalProcessorMetrics(
    int Index, 
    double UsagePercent,
    long? CurrentFrequencyHz);