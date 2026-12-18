using HostAgent.Core.Services.Enums;

namespace HostAgent.Core.Services;

public interface IServiceManager
{
    Task ExecuteAsync(string serviceId, ServiceAction action, CancellationToken cancellationToken);

    Task SetStartupModeAsync(string serviceId, ServiceStartupMode startupMode, CancellationToken cancellationToken);
}
