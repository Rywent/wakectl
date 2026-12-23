namespace HostAgent.Core.System.Components;

public record OsInformation(
    string OperatingSystem,
    string? Version,
    string? Distribution,
    string? KernelVersion,
    string OsArchitecture);
