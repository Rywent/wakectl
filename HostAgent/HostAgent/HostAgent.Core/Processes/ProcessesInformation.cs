namespace HostAgent.Core.Processes;

public record ProcessesInformation(
    DateTimeOffset Timestamp,
    IReadOnlyList<ProcessInformation> Processes);

public record ProcessInformation(
    int ProcessId,
    int? ParentProcessId,
    string Name,
    string? Owner,
    string? ExecutablePath,
    string? State,
    DateTimeOffset? StartTime,
    double? CpuUsagePercent,
    TimeSpan? TotalProcessorTime,
    long? WorkingSetBytes,
    long? PrivateMemoryBytes,
    int? ThreadCount,
    long? ReadBytes,
    long? WrittenBytes);