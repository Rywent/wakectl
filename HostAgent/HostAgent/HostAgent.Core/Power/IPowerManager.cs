namespace HostAgent.Core.Power;

public interface IPowerManager
{
    Task ExecuteAsync(PowerAction action, CancellationToken cancellationToken);
}