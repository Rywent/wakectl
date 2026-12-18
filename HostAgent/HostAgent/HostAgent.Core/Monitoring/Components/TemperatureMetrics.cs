namespace HostAgent.Core.Monitoring.Components;

public record TemperatureMetrics(
    string SensorId,
    string Name,
    double TemperatureCelsius);