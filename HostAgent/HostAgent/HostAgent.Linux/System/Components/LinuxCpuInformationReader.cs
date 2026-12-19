using System.Globalization;
using System.Runtime.InteropServices;
using HostAgent.Core.System.Components;

namespace HostAgent.Linux.System.Components;

public sealed class LinuxCpuInformationReader
{
    private const string CpuInfoPath = "/proc/cpuinfo";
    private const string CpuDevicesPath = "/sys/devices/system/cpu";
    private const long HertzPerKilohertz = 1_000;
    private const long HertzPerMegahertz = 1_000_000;

    public async Task<CpuInformation> GetCpuInformationAsync(CancellationToken cancellationToken)
    {
        var (fields, reportedProcessors, features) = ParseCpuInfo(
            await ReadTextAsync(CpuInfoPath, cancellationToken), cancellationToken);
        var onlineProcessors = await ReadTextAsync(Path.Combine(CpuDevicesPath, "online"), cancellationToken);
        var processorIds = ParseCpuList(onlineProcessors, cancellationToken);
        if (processorIds.Count == 0)
            processorIds = reportedProcessors;

        var cpuPaths = processorIds
            .Select(id => Path.Combine(CpuDevicesPath, "cpu" + id.ToString(CultureInfo.InvariantCulture)))
            .ToArray();
        var (sockets, cores) = await ReadTopologyAsync(cpuPaths, cancellationToken);
        var (minimum, nominal, maximum) = await ReadFrequenciesAsync(cpuPaths, cancellationToken);
        var (l1, l2, l3) = await ReadCacheSizesAsync(cpuPaths, cancellationToken);

        return new CpuInformation(
            Manufacturer: fields.GetValueOrDefault("vendor_id") ?? fields.GetValueOrDefault("vendor"),
            Model: fields.GetValueOrDefault("model name") ?? fields.GetValueOrDefault("Processor")
                ?? fields.GetValueOrDefault("cpu model"),
            Architecture: RuntimeInformation.OSArchitecture.ToString(),
            Family: ParseInt(fields.GetValueOrDefault("cpu family")),
            ModelId: ParseInt(fields.GetValueOrDefault("model")),
            Stepping: ParseInt(fields.GetValueOrDefault("stepping")),
            SocketCount: sockets,
            PhysicalCoreCount: cores,
            LogicalProcessorCount: processorIds.Count > 0 ? processorIds.Count : Environment.ProcessorCount,
            MinFrequencyHz: minimum,
            BaseFrequencyHz: nominal,
            MaxFrequencyHz: maximum,
            L1CacheBytes: l1,
            L2CacheBytes: l2,
            L3CacheBytes: l3,
            Features: features);
    }

    private static (Dictionary<string, string> Fields, HashSet<int> Processors, string[] Features) ParseCpuInfo(
        string? text, CancellationToken cancellationToken)
    {
        var fields = new Dictionary<string, string>(StringComparer.Ordinal);
        var processors = new HashSet<int>();
        HashSet<string>? commonFeatures = null;
        using var reader = new StringReader(text ?? string.Empty);

        while (reader.ReadLine() is { } line)
        {
            cancellationToken.ThrowIfCancellationRequested();
            var separator = line.IndexOf(':');
            if (separator <= 0)
                continue;

            var key = line[..separator].Trim();
            var value = line[(separator + 1)..].Trim();
            if (value.Length == 0)
                continue;

            fields.TryAdd(key, value);
            if (key == "processor" && ParseInt(value) is int processor)
                processors.Add(processor);

            if (key is "flags" or "Features")
            {
                var flags = value.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries);
                if (commonFeatures is null)
                    commonFeatures = new HashSet<string>(flags, StringComparer.Ordinal);
                else
                    commonFeatures.IntersectWith(flags);
            }
        }

        return (fields, processors, commonFeatures?.Order(StringComparer.Ordinal).ToArray() ?? []);
    }

    private static HashSet<int> ParseCpuList(string? text, CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        var processors = new HashSet<int>();
        if (text is null)
            return processors;

        foreach (var range in text.Split(',', StringSplitOptions.TrimEntries))
        {
            var bounds = range.Split('-', 2);
            var first = ParseInt(bounds[0]);
            var last = bounds.Length == 1 ? first : ParseInt(bounds[1]);
            if (first is not int start || last is not int end || end < start)
                return [];

            for (long id = start; id <= end; id++)
            {
                cancellationToken.ThrowIfCancellationRequested();
                processors.Add((int)id);
            }
        }

        return processors;
    }

    private static async Task<(int? Sockets, int? Cores)> ReadTopologyAsync(
        string[] cpuPaths, CancellationToken cancellationToken)
    {
        var packages = new HashSet<int>();
        var coreGroups = new HashSet<string>(StringComparer.Ordinal);
        var topologyAvailable = cpuPaths.Length > 0;
        var coreGroupsAvailable = topologyAvailable;

        foreach (var cpuPath in cpuPaths)
        {
            var topology = Path.Combine(cpuPath, "topology");
            var packageId = ParseInt(await ReadTextAsync(Path.Combine(topology, "physical_package_id"), cancellationToken));
            if (packageId is int package)
                packages.Add(package);
            else
                topologyAvailable = false;

            var siblings = await ReadTextAsync(Path.Combine(topology, "core_cpus_list"), cancellationToken)
                ?? await ReadTextAsync(Path.Combine(topology, "thread_siblings_list"), cancellationToken);
            if (siblings is not null)
                coreGroups.Add(siblings);
            else
                coreGroupsAvailable = false;
        }

        // The kernel can expose one thread per core as a fallback when topology is unavailable.
        return (topologyAvailable ? packages.Count : null,
            topologyAvailable && coreGroupsAvailable ? coreGroups.Count : null);
    }

    private static async Task<(long? Minimum, long? Base, long? Maximum)> ReadFrequenciesAsync(
        string[] cpuPaths, CancellationToken cancellationToken)
    {
        var minimums = new List<long>();
        var maximums = new List<long>();
        var baseFrequencies = new HashSet<long?>();

        cancellationToken.ThrowIfCancellationRequested();
        foreach (var policy in FindDirectories(Path.Combine(CpuDevicesPath, "cpufreq"), "policy*"))
        {
            var minimum = await ReadFrequencyAsync(policy, "cpuinfo_min_freq", HertzPerKilohertz, cancellationToken);
            var maximum = await ReadFrequencyAsync(policy, "cpuinfo_max_freq", HertzPerKilohertz, cancellationToken);
            if (minimum is long minimumHz)
                minimums.Add(minimumHz);
            if (maximum is long maximumHz)
                maximums.Add(maximumHz);

            baseFrequencies.Add(await ReadFrequencyAsync(policy, "base_frequency", HertzPerKilohertz, cancellationToken));
        }

        // Drivers without a CPUFreq base frequency can expose the ACPI nominal frequency instead.
        if (baseFrequencies.Count == 0 || baseFrequencies.SetEquals([null]))
        {
            baseFrequencies.Clear();
            foreach (var cpuPath in cpuPaths)
            {
                var cppc = Path.Combine(cpuPath, "acpi_cppc");
                baseFrequencies.Add(await ReadFrequencyAsync(cppc, "nominal_freq", HertzPerMegahertz, cancellationToken));
            }
        }

        return (minimums.Count > 0 ? minimums.Min() : null,
            baseFrequencies.Count == 1 ? baseFrequencies.Single() : null,
            maximums.Count > 0 ? maximums.Max() : null);
    }

    private static async Task<(long? L1, long? L2, long? L3)> ReadCacheSizesAsync(
        string[] cpuPaths, CancellationToken cancellationToken)
    {
        var totals = new long?[3];
        var seen = new HashSet<(int Level, string Type, string SharedProcessors)>();

        foreach (var cpuPath in cpuPaths)
        {
            cancellationToken.ThrowIfCancellationRequested();
            foreach (var cache in FindDirectories(Path.Combine(cpuPath, "cache"), "index*"))
            {
                var level = ParseInt(await ReadTextAsync(Path.Combine(cache, "level"), cancellationToken));
                if (level is not int cacheLevel || cacheLevel is < 1 or > 3)
                    continue;

                var type = await ReadTextAsync(Path.Combine(cache, "type"), cancellationToken);
                var siblings = await ReadTextAsync(Path.Combine(cache, "shared_cpu_list"), cancellationToken);
                if (type is null || siblings is null)
                    continue;

                // Shared caches appear under every logical CPU that uses them.
                var key = (cacheLevel, type, siblings);
                if (seen.Contains(key))
                    continue;

                var size = await ReadTextAsync(Path.Combine(cache, "size"), cancellationToken);
                if (ParseCacheSize(size) is long bytes)
                {
                    seen.Add(key);
                    var index = cacheLevel - 1;
                    totals[index] = (totals[index] ?? 0) + bytes;
                }
            }
        }

        return (totals[0], totals[1], totals[2]);
    }

    private static long? ParseCacheSize(string? size)
    {
        if (string.IsNullOrEmpty(size))
            return null;

        long multiplier = size[^1] switch
        {
            'K' => 1L << 10,
            'M' => 1L << 20,
            'G' => 1L << 30,
            _ => 1
        };
        var amount = multiplier == 1 ? size.AsSpan() : size.AsSpan(0, size.Length - 1);
        return ParsePositiveQuantity(amount, multiplier);
    }

    private static int? ParseInt(string? text) =>
        int.TryParse(text, NumberStyles.None, CultureInfo.InvariantCulture, out var value) ? value : null;

    private static long? ParsePositiveQuantity(ReadOnlySpan<char> text, long multiplier) =>
        long.TryParse(text, NumberStyles.None, CultureInfo.InvariantCulture, out var value) &&
        value > 0 && value <= long.MaxValue / multiplier ? value * multiplier : null;

    private static async Task<long?> ReadFrequencyAsync(
        string directory, string name, long multiplier, CancellationToken cancellationToken)
    {
        var text = await ReadTextAsync(Path.Combine(directory, name), cancellationToken);
        return ParsePositiveQuantity(text.AsSpan(), multiplier);
    }

    private static string[] FindDirectories(string path, string pattern)
    {
        try
        {
            return Directory.GetDirectories(path, pattern);
        }
        catch (Exception exception) when (exception is IOException or UnauthorizedAccessException)
        {
            return [];
        }
    }

    private static async Task<string?> ReadTextAsync(string path, CancellationToken cancellationToken)
    {
        try
        {
            var text = (await File.ReadAllTextAsync(path, cancellationToken)).Trim();
            return text.Length == 0 ? null : text;
        }
        catch (Exception exception) when (exception is IOException or UnauthorizedAccessException)
        {
            return null;
        }
    }
}
