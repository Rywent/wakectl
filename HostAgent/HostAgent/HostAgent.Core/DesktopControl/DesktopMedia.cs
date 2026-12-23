namespace HostAgent.Core.DesktopControl;

// The caller owns the returned stream.
public record DesktopMedia(Stream Content, string ContentType);
