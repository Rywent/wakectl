using HostAgent.Core.Services.Enums;

namespace HostAgent.Core.Services;

public record ServiceInformation(
    string ServiceId,
    string DisplayName,
    string? Description,
    ServiceStatus Status,
    ServiceStartupMode StartupMode,
    int? ProcessId,
    bool? CanStart,
    bool? CanStop);
