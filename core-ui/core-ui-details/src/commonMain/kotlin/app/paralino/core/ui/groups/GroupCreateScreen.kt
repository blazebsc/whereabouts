package app.paralino.core.ui.groups

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.Text
import androidx.compose.material.TextButton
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
import app.paralino.core.models.Payload
import app.paralino.core.models.data
import app.paralino.core.presentation.common.AlertDialogAction
import app.paralino.core.presentation.common.BottomSheetPickerType
import app.paralino.core.presentation.groups.edit.CreateGroupScreenEvent
import app.paralino.core.presentation.groups.edit.CreateGroupScreenUiEvent
import app.paralino.core.presentation.groups.edit.CreateGroupState
import app.paralino.core.presentation.groups.edit.CreateGroupViewModel
import app.paralino.core.ui.CoreUiState
import app.paralino.core.ui.components.ActionScaffold
import app.paralino.core.ui.components.AppButtonState
import app.paralino.core.ui.components.DefaultEmptyState
import app.paralino.core.ui.components.MessageDispatcherEffect
import app.paralino.core.ui.components.dialogs.Show
import app.paralino.core.ui.groups.components.InitialGroupContentCreationComponent
import app.paralino.core.utils.Emojis
import dev.icerock.moko.resources.compose.stringResource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

@Composable
fun GroupCreateScreenCore(
    appState: CoreUiState,
    vm: CreateGroupViewModel,
    onBottomSheetAction: (BottomSheetPickerType.EmojiPickerBottomSheet) -> Unit,
    groupUpdated: (String) -> Unit
) {

    MessageDispatcherEffect(vm, appState)
    val uiState by vm.uiState.collectAsState()

    LaunchedEffect(key1 = Unit) {
        vm.events.collectLatest { event ->
            when (event) {
                is CreateGroupScreenEvent.GroupUpdated -> {
                    delay(400)
                    groupUpdated(event.groupId)
                }

                null -> {
                    /* do nothing */
                }
            }
        }
    }

    val dialog = uiState.data?.alertDialog
    dialog?.Show {
        vm.onEvent(CreateGroupScreenUiEvent.DialogAction(AlertDialogAction(dialog, it)))
    }

    when (val finalState = uiState) {
        Payload.Loading -> {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator()
            }
        }

        is Payload.Error -> {
            DefaultEmptyState(content = stringResource(MR.strings.group_load_error))
        }

        is Payload.Success -> {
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
                            vm.updateImage(ImageSelection.NewPhoto(photo))
                        }
                    }
                }
            }
            GroupCreateScreen(
                state = finalState.data,
                onImageClick = {
                    onBottomSheetAction(BottomSheetPickerType.EmojiPickerBottomSheet(Emojis.groupEmojis))
                },
                onPickPhoto = launchPhotoPicker,
                onEvent = {
                    vm.onEvent(it)
                }
            )
        }
    }
}

@Composable
private fun GroupCreateScreen(
    state: CreateGroupState,
    onImageClick: () -> Unit,
    onPickPhoto: () -> Unit = {},
    onEvent: (CreateGroupScreenUiEvent) -> Unit
) {
    val focusManager = LocalFocusManager.current
    ActionScaffold(
        modifier = Modifier.fillMaxSize(),
        buttonState = AppButtonState.loadingStateWithCheck(state.isLoading),
        buttonText = if (state.isNewGroup) {
            stringResource(MR.strings.group_create_button_text)
        } else {
            stringResource(MR.strings.button_save)
        },
        buttonIcon = null,
        onConfirm = {
            focusManager.clearFocus()
            onEvent(CreateGroupScreenUiEvent.CreateGroup)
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
                shakeImage = state.isNewGroup,
                isImageInlineWithName = false,
                image = (state.image as? ImageSelection.Existing)?.model ?: ImageModel.placeholder(),
                imageSelection = state.image,
                name = state.name,
                namePlaceholder = null,
                maxTextLength = CreateGroupState.groupNameLengthLimit,
                hint = stringResource(MR.strings.group_create_name_placeholder),
                hasNameError = state.hasNameError,
                suggestions = state.suggestions,
                bottomContent = {
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onPickPhoto) { Text("Choose photo") }
                },
                onImageClick = onImageClick,
                onNameChanged = { onEvent(CreateGroupScreenUiEvent.OnGroupNameChange(it)) },
                onSuggestionSelected = {
                    onEvent(CreateGroupScreenUiEvent.OnGroupSuggestionClicked(it))
                }
            )
        }
    }
}