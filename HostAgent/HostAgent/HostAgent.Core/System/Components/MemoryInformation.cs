namespace HostAgent.Core.System.Components;

public record MemoryInformation(
    long TotalBytes,
    string? Type,
    long? DataRateMegatransfersPerSecond,
    int? ModuleCount,
    IReadOnlyList<MemoryModuleInformation>? Modules = null);

public record MemoryModuleInformation(
    string? Slot,
    long? CapacityBytes,
    string? Type,
    string? FormFactor,
    string? Manufacturer,
    string? PartNumber,
    long? ConfiguredDataRateMegatransfersPerSecond,
    long? RatedDataRateMegatransfersPerSecond);
