namespace HostAgent.Core.System.Components;

public record CpuInformation(
    string? Manufacturer,
    string? Model,
    string Architecture,
    int? Family,
    int? ModelId,
    int? Stepping,
    int? SocketCount,
    int? PhysicalCoreCount,
    int LogicalProcessorCount,
    long? MinFrequencyHz,
    long? BaseFrequencyHz,
    long? MaxFrequencyHz,
    long? L1CacheBytes,
    long? L2CacheBytes,
    long? L3CacheBytes,
    IReadOnlyList<string> Features);
