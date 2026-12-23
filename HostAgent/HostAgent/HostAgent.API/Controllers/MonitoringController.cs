using HostAgent.Application.DTOs.Responses.Monitoring;
using HostAgent.Application.Interfaces.Monitoring;
using Microsoft.AspNetCore.Mvc;

namespace HostAgent.API.Controllers;

[ApiController]
[Route("api/monitoring")]
public sealed class MonitoringController(IMonitoringService monitoringService) : ControllerBase
{
    [HttpGet]
    [ResponseCache(NoStore = true, Location = ResponseCacheLocation.None)]
    public async Task<ActionResult<MonitoringSnapshot>> Get(CancellationToken cancellationToken)
    {
        var snapshot = await monitoringService.GetAsync(cancellationToken);
        if (snapshot is { Cpu: null, Memory: null, Gpus: null, Disks: null, Network: null, Temperatures: null })
            return Problem(statusCode: StatusCodes.Status503ServiceUnavailable, title: "Monitoring is unavailable.");

        return Ok(snapshot);
    }
}
