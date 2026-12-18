namespace HostAgent.Core.Processes;

public interface IProcessMonitor
{
    Task<ProcessesInformation> GetProcessesAsync(CancellationToken cancellationToken);
}
