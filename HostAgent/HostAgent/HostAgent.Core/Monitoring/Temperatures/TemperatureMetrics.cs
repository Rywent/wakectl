namespace HostAgent.Core.Monitoring.Temperatures;

public record TemperatureMetrics(
    DateTimeOffset Timestamp,
    string SensorId,
    string Name,
    double TemperatureCelsius);
