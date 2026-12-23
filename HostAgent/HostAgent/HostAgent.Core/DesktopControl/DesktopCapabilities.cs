using HostAgent.Core.DesktopControl.Enums;

namespace HostAgent.Core.DesktopControl;

public record DesktopCapabilities(
    DesktopCaptureCapability Screenshot,
    DesktopCaptureCapability Recording,
    IReadOnlyList<DesktopDisplay> Displays,
    bool CanOpenActions);

public record DesktopCaptureCapability(DesktopCaptureMode Mode, string? UnavailableReason = null);

public record DesktopDisplay(
    string DisplayId,
    string Name,
    int Width,
    int Height,
    bool IsPrimary);
