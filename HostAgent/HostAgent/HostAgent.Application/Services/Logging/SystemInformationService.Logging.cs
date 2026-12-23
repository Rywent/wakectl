using Microsoft.Extensions.Logging;

namespace HostAgent.Application.Services.System;

public sealed partial class SystemInformationService
{
    [LoggerMessage(
        EventId = 1001,
        Level = LogLevel.Debug,
        Message = "Collected system information in {ElapsedMilliseconds:F1} ms.")]
    private static partial void LogSystemInformationCollected(ILogger logger, double elapsedMilliseconds);
}
