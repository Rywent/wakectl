namespace HostAgent.Core.System;

public interface ISystemInfoProvider
{
    Task<SystemInformation> GetAsync(CancellationToken cancellationToken);
}
