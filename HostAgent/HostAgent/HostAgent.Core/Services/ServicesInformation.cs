namespace HostAgent.Core.Services;

public record ServicesInformation(
    DateTimeOffset Timestamp,
    IReadOnlyList<ServiceInformation> Services);