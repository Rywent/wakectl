using HostAgent.Core.DesktopControl.Enums;

namespace HostAgent.Core.DesktopControl;

public record ScreenRecording(
    Guid RecordingId,
    ScreenRecordingStatus Status,
    ScreenRecordingDuration Duration,
    DateTimeOffset CreatedAt,
    DateTimeOffset? CompletedAt,
    string? ErrorMessage);
