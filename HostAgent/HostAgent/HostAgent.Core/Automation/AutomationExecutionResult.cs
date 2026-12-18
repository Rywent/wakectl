using HostAgent.Core.Automation.Enums;

namespace HostAgent.Core.Automation;

public record AutomationExecutionResult(
    Guid ExecutionId,
    string AutomationId,
    AutomationExecutionStatus Status,
    DateTimeOffset StartedAt,
    DateTimeOffset CompletedAt,
    int? ExitCode,
    string? ErrorMessage);
