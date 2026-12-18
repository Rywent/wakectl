namespace HostAgent.Core.Automation;

public interface IAutomationManager
{
    Task<IReadOnlyList<AutomationInformation>> GetAutomationsAsync(CancellationToken cancellationToken);

    Task<AutomationExecutionResult> ExecuteAsync(string automationId, CancellationToken cancellationToken);
}
