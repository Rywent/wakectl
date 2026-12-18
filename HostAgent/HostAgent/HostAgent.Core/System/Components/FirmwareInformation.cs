namespace HostAgent.Core.System.Components;

public record FirmwareInformation(
    string? Manufacturer,
    string? Version,
    DateOnly? ReleaseDate,
    string? BootMode);
