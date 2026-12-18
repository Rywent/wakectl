namespace HostAgent.Core.Automation;

public record AutomationInformation(
    string AutomationId,
    string Name,
    string? Description,
    bool Enabled,
    TimeSpan Timeout);
