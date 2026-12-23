using HostAgent.Core.System;
using HostAgent.Linux.System.Components;
using HostAgent.Linux.Utils;

namespace HostAgent.Linux.System;

public sealed class LinuxSystemInformation : ISystemInfoProvider
{
    private readonly LinuxHostInformationReader _hostReader = new();
    private readonly LinuxOsInformationReader _osReader = new();
    private readonly LinuxCpuInformationReader _cpuReader = new();
    private readonly LinuxMemoryInformationReader _memoryReader = new();
    private readonly LinuxGpuInformationReader _gpuReader = new();
    private readonly LinuxMotherboardInformationReader _motherboardReader = new();
    private readonly LinuxFirmwareInformationReader _firmwareReader = new();
    private readonly LinuxDiskInformationReader _diskReader = new();
    private readonly LinuxNetworkInterfaceInformationReader _networkReader = new();

    public async Task<SystemInformation> GetAsync(CancellationToken cancellationToken)
    {
        var pciDevices = await LinuxPci.ReadDevicesAsync(cancellationToken);
        return new SystemInformation(
            HostInformation: await _hostReader.GetHostInformationAsync(cancellationToken),
            OsInformation: await _osReader.GetOsInformationAsync(cancellationToken),
            CpuInformation: await _cpuReader.GetCpuInformationAsync(cancellationToken),
            MemoryInformation: await _memoryReader.GetMemoryInformationAsync(cancellationToken),
            Gpus: await _gpuReader.GetGpuInformationAsync(pciDevices, cancellationToken),
            MotherboardInformation: await _motherboardReader.GetMotherboardInformationAsync(pciDevices, cancellationToken),
            FirmwareInformation: await _firmwareReader.GetFirmwareInformationAsync(cancellationToken),
            Disks: await _diskReader.GetDiskInformationAsync(cancellationToken),
            NetworkInterfaces: await _networkReader.GetNetworkInterfaceInformationAsync(cancellationToken));
    }
}
