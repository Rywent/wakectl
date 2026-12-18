using HostAgent.Core.Diagnostics.Enums;

namespace HostAgent.Core.Diagnostics;

public record AgentInformation(
    string AgentId,
    string Version,
    DateTimeOffset StartedAt,
    TimeSpan Uptime,
    ConnectionStatus ConnectionStatus,
    DateTimeOffset? LastConnectedAt,
    DateTimeOffset? LastHeartbeatAt);
