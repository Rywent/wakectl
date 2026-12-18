namespace HostAgent.Core.System.Components;

public record DiskInformation(
    string Name,
    string? Model,
    string? MediaType,
    long? CapacityBytes,
    string? InterfaceType);
