using HostAgent.Application.Interfaces.System;
using HostAgent.Core.System;
using Microsoft.AspNetCore.Mvc;

namespace HostAgent.API.Controllers;

[ApiController]
[Route("api/system")]
public sealed class SystemController(ISystemInformationService systemInformationService) : ControllerBase
{
    [HttpGet]
    public async Task<ActionResult<SystemInformation>> Get(CancellationToken cancellationToken)
    {
        var information = await systemInformationService.GetAsync(cancellationToken);
        return Ok(information);
    }
}
