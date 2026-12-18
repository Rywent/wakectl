namespace HostAgent.Core.System.Components;

public record GpuInformation(
    string DeviceId,
    string? Manufacturer,
    string? Model,
    long? VideoMemoryBytes,
    string? DriverVersion);
