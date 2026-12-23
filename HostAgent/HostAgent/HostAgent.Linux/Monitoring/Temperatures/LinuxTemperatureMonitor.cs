using System.Globalization;
using HostAgent.Core.Monitoring.Temperatures;

namespace HostAgent.Linux.Monitoring.Temperatures;

public sealed class LinuxTemperatureMonitor : ITemperatureMonitor
{
    private const string HwmonPath = "/sys/class/hwmon";
    private const string InputSuffix = "_input";

    public async Task<IReadOnlyList<TemperatureMetrics>> GetMetricsAsync(CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();

        var readings = new List<TemperatureMetrics>();
        foreach (var chipPath in FindEntries(HwmonPath, "hwmon*"))
        {
            cancellationToken.ThrowIfCancellationRequested();
            var chipId = Path.GetFileName(chipPath);
            var chipName = await ReadAttributeAsync(Path.Combine(chipPath, "name"), cancellationToken);

            cancellationToken.ThrowIfCancellationRequested();
            foreach (var inputPath in FindEntries(chipPath, $"temp*{InputSuffix}"))
            {
                var input = await ReadAttributeAsync(inputPath, cancellationToken);
                if (!int.TryParse(input, NumberStyles.AllowLeadingSign, CultureInfo.InvariantCulture,
                        out var millidegrees))
                    continue;

                var channelPath = inputPath[..^InputSuffix.Length];
                var fault = await ReadAttributeAsync($"{channelPath}_fault", cancellationToken);
                if (fault == "1")
                    continue;

                var channel = Path.GetFileName(channelPath);
                var label = await ReadAttributeAsync($"{channelPath}_label", cancellationToken);
                var name = $"{chipName ?? chipId} {label ?? channel}";

                readings.Add(new TemperatureMetrics(
                    Timestamp: DateTimeOffset.UtcNow,
                    SensorId: $"{chipId}/{channel}",
                    Name: name,
                    TemperatureCelsius: millidegrees / 1_000.0));
            }
        }

        return readings;
    }

    private static string[] FindEntries(string path, string pattern)
    {
        try
        {
            return Directory.GetFileSystemEntries(path, pattern);
        }
        catch (IOException)
        {
            return [];
        }
        catch (UnauthorizedAccessException)
        {
            return [];
        }
    }

    private static async Task<string?> ReadAttributeAsync(string path, CancellationToken cancellationToken)
    {
        try
        {
            var value = (await File.ReadAllTextAsync(path, cancellationToken)).Trim();
            return value.Length > 0 ? value : null;
        }
        catch (IOException)
        {
            return null;
        }
        catch (UnauthorizedAccessException)
        {
            return null;
        }
    }
}
