using HostAgent.Core.DesktopControl.Enums;

namespace HostAgent.Core.DesktopControl;

public interface IDesktopManager
{
    Task<DesktopCapabilities> GetCapabilitiesAsync(CancellationToken cancellationToken);

    // A null display ID lets the host choose the source or use the only available display.
    Task<DesktopMedia> TakeScreenshotAsync(string? displayId, CancellationToken cancellationToken);

    Task<ScreenRecording> StartRecordingAsync(
        ScreenRecordingDuration duration,
        string? displayId,
        CancellationToken cancellationToken);

    Task<ScreenRecording?> GetRecordingAsync(Guid recordingId, CancellationToken cancellationToken);

    Task<DesktopMedia?> OpenRecordingAsync(Guid recordingId, CancellationToken cancellationToken);

    Task<IReadOnlyList<DesktopOpenAction>> GetOpenActionsAsync(CancellationToken cancellationToken);

    Task OpenAsync(string actionId, CancellationToken cancellationToken);
}
