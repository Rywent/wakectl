using HostAgent.Core.Monitoring.Cpu;
using HostAgent.Core.Monitoring.Disks;
using HostAgent.Core.Monitoring.Gpu;
using HostAgent.Core.Monitoring.Memory;
using HostAgent.Core.Monitoring.Network;
using HostAgent.Core.Monitoring.Temperatures;

namespace HostAgent.Application.DTOs.Responses.Monitoring;

public sealed record MonitoringSnapshot(
    DateTimeOffset Timestamp,
    CpuMetrics? Cpu,
    MemoryMetrics? Memory,
    IReadOnlyList<GpuMetrics>? Gpus,
    DiskMetrics? Disks,
    NetworkMetrics? Network,
    IReadOnlyList<TemperatureMetrics>? Temperatures);
