namespace HostAgent.Core.Processes;

public interface IProcessManager
{
    Task<ProcessIdentity> StartAsync(string applicationId, CancellationToken cancellationToken);

    Task TerminateAsync(ProcessIdentity process, CancellationToken cancellationToken);
}
