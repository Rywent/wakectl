namespace HostAgent.Core.System.Components;

public record GpuInformation(
    string? Manufacturer,
    string? Model,
    long? VideoMemoryBytes,
    string? DriverVersion);
