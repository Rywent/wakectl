using HostAgent.Core.System;

namespace HostAgent.Application.Interfaces.System;

public interface ISystemInformationService
{
    Task<SystemInformation> GetAsync(CancellationToken cancellationToken);
}
