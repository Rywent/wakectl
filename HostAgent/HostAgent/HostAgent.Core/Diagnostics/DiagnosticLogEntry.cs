using HostAgent.Core.Diagnostics.Enums;

namespace HostAgent.Core.Diagnostics;

public record DiagnosticLogEntry(
    DateTimeOffset Timestamp,
    string Source,
    DiagnosticLogLevel Level,
    string Message);
