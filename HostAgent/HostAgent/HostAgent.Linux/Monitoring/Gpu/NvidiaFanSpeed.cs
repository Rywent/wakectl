using System.Runtime.InteropServices;
using HostAgent.Core.Monitoring.Gpu;

namespace HostAgent.Linux.Monitoring.Gpu;

internal static class NvidiaFanSpeed
{
    private const string LibraryName = "libnvidia-ml.so.1";
    private const int Success = 0;
    private const uint FirstFan = 0;

    // NVML encodes the structure size in the low bits and its version in the high byte.
    private static readonly uint FanSpeedInfoVersion = (uint)Marshal.SizeOf<FanSpeedInfo>() | (1u << 24);

    public static void AddReadings(List<GpuMetrics> readings, CancellationToken cancellationToken)
    {
        if (readings.Count == 0)
            return;

        cancellationToken.ThrowIfCancellationRequested();
        try
        {
            if (Initialize() != Success)
                return;

            try
            {
                for (var index = 0; index < readings.Count; index++)
                {
                    cancellationToken.ThrowIfCancellationRequested();
                    var reading = readings[index];
                    if (GetDeviceByPciBusId(reading.DeviceId, out var device) != Success)
                        continue;

                    var fan = new FanSpeedInfo { Version = FanSpeedInfoVersion, FanIndex = FirstFan };
                    if (GetFanSpeedRpm(device, ref fan) == Success && fan.SpeedRpm <= int.MaxValue)
                    {
                        readings[index] = reading with { FanSpeedRpm = (int)fan.SpeedRpm };
                    }
                }
            }
            finally
            {
                Shutdown();
            }
        }
        catch (DllNotFoundException)
        {
            // NVML is an optional dependency provided by the NVIDIA driver.
        }
        catch (EntryPointNotFoundException)
        {
            // Older versions of NVML may not expose fan speed in RPM.
        }
    }

    [DllImport(LibraryName, EntryPoint = "nvmlInit_v2", CallingConvention = CallingConvention.Cdecl)]
    private static extern int Initialize();

    [DllImport(LibraryName, EntryPoint = "nvmlShutdown", CallingConvention = CallingConvention.Cdecl)]
    private static extern int Shutdown();

    [DllImport(LibraryName, EntryPoint = "nvmlDeviceGetHandleByPciBusId_v2", CallingConvention = CallingConvention.Cdecl)]
    private static extern int GetDeviceByPciBusId([MarshalAs(UnmanagedType.LPUTF8Str)] string pciBusId, out nint device);

    [DllImport(LibraryName, EntryPoint = "nvmlDeviceGetFanSpeedRPM", CallingConvention = CallingConvention.Cdecl)]
    private static extern int GetFanSpeedRpm(nint device, ref FanSpeedInfo fanSpeed);

    [StructLayout(LayoutKind.Sequential)]
    private struct FanSpeedInfo
    {
        public uint Version;
        public uint FanIndex;
        public uint SpeedRpm;
    }
}
