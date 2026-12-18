namespace HostAgent.Core.System.Components;

public record HostInformation(
    string HostName,
    DateTimeOffset? BootTime,
    TimeSpan Uptime,
    string? Manufacturer,
    string? Model,
    string? VirtualizationType);
