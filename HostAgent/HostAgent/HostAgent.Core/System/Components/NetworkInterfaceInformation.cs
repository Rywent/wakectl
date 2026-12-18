namespace HostAgent.Core.System.Components;

public record NetworkInterfaceInformation(
    string InterfaceId,
    string Name,
    string? InterfaceType,
    string? MacAddress,
    IReadOnlyList<string> IpAddresses,
    int? Mtu,
    long? LinkSpeedBitsPerSecond);
