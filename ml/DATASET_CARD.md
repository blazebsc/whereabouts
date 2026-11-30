# Whereabouts Driving Sensor Data

Real smartphone sensor recordings collected with the Whereabouts app
(a self-hosted fork of Paralino) on a Samsung Galaxy S23.

## Files

- `drive_home.csv` — 5.6 min of driving from school to home. 35,353 samples at 50 Hz. Max speed 57 km/h. Route: 3.3 km.
- `drive_trip.csv` — 1.6 min of walking to the car with the phone in hand. 10,157 samples. Max speed 18 km/h.

## Columns

| Column | Description |
|---|---|
| timestamp_ms | Unix epoch in milliseconds |
| accel_x/y/z | 3-axis accelerometer (m/s², includes gravity) |
| gyro_x/y/z | 3-axis gyroscope (rad/s) |
| pressure_pa | Barometric pressure (Pa) |
| speed_mps | GPS speed (m/s) |

GPS coordinates (lat/lng) are recorded by the app for the device owner's
own route tracking but are stripped from this public copy for privacy.
The crash detection model trains on accelerometer data only.

## License

The recorded data is from the device owner's own driving and contains no
personal information beyond GPS coordinates of public roads. Released
under AGPL-3.0 alongside the Whereabouts fork.
