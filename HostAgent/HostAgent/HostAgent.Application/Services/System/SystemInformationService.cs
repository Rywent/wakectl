using System.Diagnostics;
using HostAgent.Application.Interfaces.System;
using HostAgent.Core.System;
using Microsoft.Extensions.Logging;

namespace HostAgent.Application.Services.System;

public sealed partial class SystemInformationService(
    ISystemInfoProvider systemInfoProvider,
    ILogger<SystemInformationService> logger) : ISystemInformationService
{
    public async Task<SystemInformation> GetAsync(CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();

        var started = Stopwatch.GetTimestamp();
        var information = await systemInfoProvider.GetAsync(cancellationToken);
        LogSystemInformationCollected(logger, Stopwatch.GetElapsedTime(started).TotalMilliseconds);

        return information;
    }
}
