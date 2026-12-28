package app.paralino.core.ui.settings.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.TextButton
import androidx.compose.material.Text
import androidx.compose.runtime.rememberCoroutineScope
import app.paralino.core.domain.image.ImageSelection
import app.paralino.core.domain.image.PickedImageResult
import app.paralino.core.models.base.ImageModel
import app.paralino.core.presentation.imagepicker.ImageCropConfig
import app.paralino.core.presentation.imagepicker.ImageProcessor
import app.paralino.core.ui.imagepicker.rememberPhotoPickerLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.paralino.core.resources.moko.*
import app.paralino.core.presentation.common.BottomSheetPickerType
import app.paralino.core.presentation.settings.editprofile.EditProfileScreenEvent
import app.paralino.core.presentation.settings.editprofile.EditProfileScreenState
import app.paralino.core.presentation.settings.editprofile.EditProfileViewModel
import app.paralino.core.ui.CoreUiState
import app.paralino.core.ui.components.ActionScaffold
import app.paralino.core.ui.components.AppButtonState
import app.paralino.core.ui.components.MessageDispatcherEffect
import app.paralino.core.ui.groups.components.InitialGroupContentCreationComponent
import app.paralino.core.utils.Emojis
import dev.icerock.moko.resources.compose.stringResource
import kotlinx.coroutines.flow.collectLatest

@Composable
fun EditProfileScreen(
    appState: CoreUiState,
    vm: EditProfileViewModel,
    onBottomSheetAction: (BottomSheetPickerType.EmojiPickerBottomSheet) -> Unit,
    onExit: () -> Unit
) {

    MessageDispatcherEffect(vm, appState)
    val uiState by vm.uiState.collectAsState(initial = EditProfileScreenState())

    LaunchedEffect(key1 = Unit) {
        vm.events.collectLatest { event ->
            when (event) {
                EditProfileScreenEvent.ProfileUpdated -> {
                    onExit()
                }
                null -> {
                    /* do nothing */
                }
            }
        }
    }

    val scope = rememberCoroutineScope()
    val launchPhotoPicker = rememberPhotoPickerLauncher { result ->
        if (result is PickedImageResult.Picked) {
            scope.launch {
                val photo = withContext(Dispatchers.Default) {
                    runCatching {
                        val decoded = ImageProcessor.decode(result.bytes, maxSize = 2048) ?: return@runCatching null
                        val cropped = ImageProcessor.crop(decoded, ImageCropConfig(), outputSize = 512)
                        ImageProcessor.encodeJpeg(cropped, quality = 75)
                    }.getOrNull()
                }
                if (photo != null && photo.isNotEmpty()) {
                    vm.onImageChange(ImageSelection.NewPhoto(photo))
                }
            }
        }
    }
    EditProfileScreen(
        state = uiState,
        canShakeImage = false,
        onImageClick = {
            onBottomSheetAction(BottomSheetPickerType.EmojiPickerBottomSheet(Emojis.userEmojis))
        },
        onPickPhoto = launchPhotoPicker,
        onNameChange = { vm.onNameChange(it) },
        onConfirm = { vm.proceed() }
    )
}

@Composable
fun EditProfileScreen(
    state: EditProfileScreenState,
    canShakeImage: Boolean,
    onImageClick: () -> Unit,
    onPickPhoto: () -> Unit = {},
    onNameChange: (String) -> Unit,
    onConfirm: () -> Unit,
) {
    val focusManager = LocalFocusManager.current

    ActionScaffold(
        modifier = Modifier.fillMaxSize(),
        buttonState = AppButtonState.loadingStateWithCheck(state.actionLoading),
        buttonText = stringResource(MR.strings.button_save),
        buttonIcon = null,
        onConfirm = {
            focusManager.clearFocus()
            onConfirm()
        }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    focusManager.clearFocus()
                }
                .padding(horizontal = 20.dp)
        ) {
            InitialGroupContentCreationComponent(
                modifier = Modifier.fillMaxSize().padding(it),
                focusManager = focusManager,
                shakeImage = canShakeImage,
                isImageInlineWithName = false,
                image = (state.image as? ImageSelection.Existing)?.model ?: ImageModel.placeholder(),
                imageSelection = state.image,
                name = state.name,
                namePlaceholder = null,
                maxTextLength = EditProfileScreenState.profileNameLengthLimit,
                hint = stringResource(MR.strings.settings_profile_name_placeholder),
                hasNameError = state.hasNameError,
                suggestions = emptyList(),
                bottomContent = {
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onPickPhoto) { Text("Choose photo") }
                },
                onImageClick = onImageClick,
                onNameChanged = onNameChange,
                onSuggestionSelected = {}
            )
        }
    }
}