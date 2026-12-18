using HostAgent.Core.Monitoring.Components;


namespace HostAgent.Core.Monitoring;

public record SystemMetrics(
    CpuMetrics CpuMetrics,
    MemoryMetrics MemoryMetrics,
    GpuMetrics GpuMetrics,
    TemperatureMetrics TemperatureMetrics);