namespace HostAgent.Core.System.Components;

public record CpuInformation(
    string? Manufacturer,
    string? Model,
    int? PhysicalCoreCount,
    int LogicalProcessorCount,
    long? BaseFrequencyHz,
    long? MaxFrequencyHz,
    long? L1CacheBytes,
    long? L2CacheBytes,
    long? L3CacheBytes);