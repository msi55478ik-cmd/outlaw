package com.jarves.mh.ui

import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.jarves.mh.ui.design.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.runtime.AgentDiagnostics
import com.jarves.mh.ui.design.CodeTextStyle
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Shows the Antigravity sign-in/status log so the person can copy it for support. */
@Composable
fun AgentDiagnosticsDialog(onDismiss: () -> Unit, initialText: String? = null) {
    val context = LocalContext.current
    @Suppress("DEPRECATION") // B0: LocalClipboard (suspend) migration is lane T/M work, not a mechanical bump
    val clipboard = LocalClipboardManager.current
    var text by remember { mutableStateOf(initialText ?: "") }
    if (initialText == null) {
        LaunchedEffect(Unit) { text = withContext(Dispatchers.IO) { AgentDiagnostics.read(context) } }
    }
    val copiedLabel = stringResource(R.string.hci_diag_copied)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hci_diag_title)) },
        text = {
            Column {
                Surface(
                    color = OutlawTheme.colors.codeBackground,
                    shape = Radius.shapeS,
                    modifier = Modifier.fillMaxWidth().padding(top = Space.s3),
                ) {
                    Box(
                        Modifier
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(Space.s3),
                    ) {
                        Text(
                            text.ifBlank { stringResource(R.string.hci_diag_empty) },
                            style = CodeTextStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize),
                            color = OutlawTheme.colors.textPrimary,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank(),
                onClick = {
                    clipboard.setText(AnnotatedString(text))
                    Toast.makeText(context, copiedLabel, Toast.LENGTH_SHORT).show()
                },
            ) { Text(stringResource(R.string.hci_diag_copy)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.hci_close)) }
        },
    )
}
