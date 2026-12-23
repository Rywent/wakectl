using HostAgent.Application.DTOs.Responses.Monitoring;

namespace HostAgent.Application.Interfaces.Monitoring;

public interface IMonitoringService
{
    Task<MonitoringSnapshot> GetAsync(CancellationToken cancellationToken);
}
