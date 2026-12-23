using HostAgent.Application.Interfaces.Monitoring;
using HostAgent.Application.Interfaces.System;
using HostAgent.Application.Services.Monitoring;
using HostAgent.Application.Services.System;
using HostAgent.Core.Monitoring.Cpu;
using HostAgent.Core.Monitoring.Disks;
using HostAgent.Core.Monitoring.Gpu;
using HostAgent.Core.Monitoring.Memory;
using HostAgent.Core.Monitoring.Network;
using HostAgent.Core.Monitoring.Temperatures;
using HostAgent.Core.System;
using HostAgent.Linux.Monitoring.Cpu;
using HostAgent.Linux.Monitoring.Disks;
using HostAgent.Linux.Monitoring.Gpu;
using HostAgent.Linux.Monitoring.Memory;
using HostAgent.Linux.Monitoring.Network;
using HostAgent.Linux.Monitoring.Temperatures;
using HostAgent.Linux.System;

var builder = WebApplication.CreateBuilder(args);

builder.Services.AddControllers();
builder.Services.AddOpenApi();
builder.Services.AddProblemDetails();
builder.Services.AddScoped<ISystemInformationService, SystemInformationService>();
builder.Services.AddScoped<IMonitoringService, MonitoringService>();

if (OperatingSystem.IsLinux())
{
    builder.Services.AddSingleton<ISystemInfoProvider, LinuxSystemInformation>();
    builder.Services.AddSingleton<ICpuMonitor, LinuxCpuMonitor>();
    builder.Services.AddSingleton<IMemoryMonitor, LinuxMemoryMonitor>();
    builder.Services.AddSingleton<IGpuMonitor, LinuxGpuMonitor>();
    builder.Services.AddSingleton<IDiskMonitor, LinuxDiskMonitor>();
    builder.Services.AddSingleton<INetworkMonitor, LinuxNetworkMonitor>();
    builder.Services.AddSingleton<ITemperatureMonitor, LinuxTemperatureMonitor>();
}
else
{
    throw new PlatformNotSupportedException("HostAgent system information is currently available on Linux.");
}

var app = builder.Build();

app.UseExceptionHandler();

if (app.Environment.IsDevelopment())
{
    app.MapOpenApi();
}

if (app.Configuration.GetValue("HttpsRedirection:Enabled", true))
{
    app.UseHttpsRedirection();
}

app.MapControllers();
app.Run();
