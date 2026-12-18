namespace HostAgent.Core.Services;

public interface IServiceMonitor
{
    Task<ServicesInformation> GetServicesInformationAsync(CancellationToken cancellationToken);
}
