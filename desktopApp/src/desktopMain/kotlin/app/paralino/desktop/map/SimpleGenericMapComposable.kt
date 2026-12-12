package app.paralino.desktop.map

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.paralino.core.models.location.LatLng
import app.paralino.core.models.settings.MapsSDKProvider
import app.paralino.core.presentation.map.MapPinData

// Desktop twin of Android's SimpleGenericMapComposable: the
// MapLibre branch is shared verbatim; Google Maps has no desktop
// backend, so it falls back to the unavailable placeholder (the
// free/self-hosted build resolves to MAPLIBRE anyway).
@Composable
fun SimpleGenericMapComposable(
    modifier: Modifier = Modifier,
    mapsSDKProvider: MapsSDKProvider?,
    markers: List<MapPinData>,
    fallbackCenterLatLng: LatLng?,
    zoomLevel: Float,
    canTapOnCircles: Boolean,
    isSatelliteMode: Boolean,
    isSystemInDarkTheme: Boolean,
    onMapCameraSettled: (LatLng) -> Unit,
    onMapInteraction: (Boolean) -> Unit,
    onMapTap: (lat: Double, lng: Double) -> Unit,
    onMapLongPress: (lat: Double, lng: Double) -> Unit,
) {
    when (mapsSDKProvider) {
        is MapsSDKProvider.MAPLIBRE -> {
            MapLibreSimpleMapComposable(
                modifier = modifier,
                mapsSDKProvider = mapsSDKProvider,
                isSystemInDarkTheme = isSystemInDarkTheme,
                markers = markers,
                fallbackCenterLatLng = fallbackCenterLatLng,
                zoomLevel = zoomLevel.toDouble(),
                isSatelliteMode = isSatelliteMode,
                canTapOnCircles = canTapOnCircles,
                onMapCameraSettled = onMapCameraSettled,
                onMapInteraction = onMapInteraction,
                onMapTap = onMapTap,
                onMapLongPress = onMapLongPress,
            )
        }

        MapsSDKProvider.GOOGLE,
        MapsSDKProvider.NONE -> {
            MapUnavailablePlaceholder(modifier = modifier)
        }

        null -> {}
    }
}
