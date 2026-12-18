namespace HostAgent.Core.Diagnostics;

public interface IDiagnosticsProvider
{
    Task<AgentInformation> GetAgentInformationAsync(CancellationToken cancellationToken);

    Task<IReadOnlyList<DiagnosticLogEntry>> GetLogsAsync(
        DateTimeOffset? since,
        int limit,
        CancellationToken cancellationToken);
}
