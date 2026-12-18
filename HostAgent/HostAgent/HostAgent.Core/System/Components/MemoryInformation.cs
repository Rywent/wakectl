namespace HostAgent.Core.System.Components;

public record MemoryInformation(
    long TotalBytes,
    string? Type,
    long? DataRateMegatransfersPerSecond,
    int? ModuleCount);
