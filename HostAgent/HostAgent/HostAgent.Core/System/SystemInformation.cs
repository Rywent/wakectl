using HostAgent.Core.System.Components;

namespace HostAgent.Core.System;

public record SystemInformation(
    HostInformation HostInformation,
    OsInformation OsInformation,
    CpuInformation CpuInformation,
    MemoryInformation MemoryInformation,
    IReadOnlyList<GpuInformation> Gpus,
    MotherboardInformation? MotherboardInformation,
    FirmwareInformation? FirmwareInformation,
    IReadOnlyList<DiskInformation> Disks,
    IReadOnlyList<NetworkInterfaceInformation> NetworkInterfaces);
