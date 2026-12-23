using HostAgent.Application.DTOs.Responses.Monitoring;
using HostAgent.Application.Interfaces.Monitoring;
using HostAgent.Core.Monitoring.Cpu;
using HostAgent.Core.Monitoring.Disks;
using HostAgent.Core.Monitoring.Gpu;
using HostAgent.Core.Monitoring.Memory;
using HostAgent.Core.Monitoring.Network;
using HostAgent.Core.Monitoring.Temperatures;
using Microsoft.Extensions.Logging;

namespace HostAgent.Application.Services.Monitoring;

public sealed partial class MonitoringService(
    ICpuMonitor cpuMonitor,
    IMemoryMonitor memoryMonitor,
    IGpuMonitor gpuMonitor,
    IDiskMonitor diskMonitor,
    INetworkMonitor networkMonitor,
    ITemperatureMonitor temperatureMonitor,
    ILogger<MonitoringService> logger) : IMonitoringService
{
    public async Task<MonitoringSnapshot> GetAsync(CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();

        var cpu = ReadAsync("CPU", cpuMonitor.GetMetricsAsync, cancellationToken);
        var memory = ReadAsync("memory", memoryMonitor.GetMetricsAsync, cancellationToken);
        var gpus = ReadAsync("GPU", gpuMonitor.GetMetricsAsync, cancellationToken);
        var disks = ReadAsync("disks", diskMonitor.GetMetricsAsync, cancellationToken);
        var network = ReadAsync("network", networkMonitor.GetMetricsAsync, cancellationToken);
        var temperatures = ReadAsync("temperatures", temperatureMonitor.GetMetricsAsync, cancellationToken);
        await Task.WhenAll(cpu, memory, gpus, disks, network, temperatures);

        return new MonitoringSnapshot(DateTimeOffset.UtcNow, await cpu, await memory, await gpus,
            await disks, await network, await temperatures);
    }

    private async Task<T?> ReadAsync<T>(string name, Func<CancellationToken, Task<T>> read,
        CancellationToken cancellationToken) where T : class
    {
        try
        {
            return await read(cancellationToken);
        }
        catch (Exception exception) when (exception is IOException or UnauthorizedAccessException or InvalidDataException)
        {
            cancellationToken.ThrowIfCancellationRequested();
            LogMonitorUnavailable(logger, name, exception);
            return null;
        }
    }

    [LoggerMessage(EventId = 1002, Level = LogLevel.Debug, Message = "Could not collect {Monitor} metrics.")]
    private static partial void LogMonitorUnavailable(ILogger logger, string monitor, Exception exception);
}
