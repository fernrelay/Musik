package com.qingyin.a306player.ui.glass

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun DialogInput(value: String, change: (String) -> Unit, hint: String,
    modifier: Modifier = Modifier.fillMaxWidth(), label: String = hint,
    keyboard: KeyboardType = KeyboardType.Text, enabled: Boolean = true, onDone: (() -> Unit)? = null) {
    val p = LocalGlassPalette.current
    val focus = LocalFocusManager.current
    val ime = LocalSoftwareKeyboardController.current
    fun finishInput() {
        if (onDone != null && value.isNotBlank()) {
            ime?.hide()
            focus.clearFocus(force = true)
            onDone()
        }
    }
    // The key-up belongs to this field too. Removing the form on key-down
    // would deliver the release to a control on the page behind it.
    val submitKey = if (onDone == null) Modifier else Modifier.onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        if (key.keyCode == android.view.KeyEvent.KEYCODE_ENTER ||
            key.keyCode == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (key.action == android.view.KeyEvent.ACTION_UP && !key.isCanceled) finishInput()
            true
        } else false
    }
    BasicTextField(value, change, modifier.then(submitKey).semantics { contentDescription = label },
        singleLine = true, enabled = enabled, textStyle = TextStyle(color = p.text, fontSize = 15.sp),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = if (onDone == null) ImeAction.Default else ImeAction.Done),
        keyboardActions = if (onDone == null) KeyboardActions.Default else KeyboardActions(onDone = { finishInput() }),
        cursorBrush = SolidColor(p.accent),
        decorationBox = { field ->
            LiquidGlassSurface(Modifier.fillMaxWidth(), shape=RoundedCornerShape(16.dp),
                surfaceColor = p.glassTint, treatment=GlassTreatment.SearchField, blurRadius=2.dp) {
                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .padding(horizontal = 14.dp, vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(hint, color = p.secondary, fontSize = 15.sp)
                    field()
                }
            }
        })
}
