using System.Globalization;

namespace HostAgent.Linux.Utils;

internal static class LinuxFiles
{
    public static async Task<string?> ReadOptionalTextAsync(string path, CancellationToken cancellationToken)
    {
        try
        {
            var value = (await File.ReadAllTextAsync(path, cancellationToken)).Trim();
            return value.Length > 0 ? value : null;
        }
        catch (Exception exception) when (exception is IOException or UnauthorizedAccessException)
        {
            return null;
        }
    }

    public static string[] FindDirectories(string path, string pattern)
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

    public static async Task<long?> ReadUnsignedAsync(string path, CancellationToken cancellationToken)
    {
        var value = await ReadOptionalTextAsync(path, cancellationToken);
        return long.TryParse(value, NumberStyles.None, CultureInfo.InvariantCulture, out var number) ? number : null;
    }
}
