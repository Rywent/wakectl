namespace HostAgent.Core.Processes;

public record ProcessIdentity(
    int ProcessId,
    DateTimeOffset StartTime);
