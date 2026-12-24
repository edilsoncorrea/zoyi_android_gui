package app.zoyi.scope.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.zoyi.scope.core.Say

@Composable
fun tr(@StringRes id: Int, vararg args: Any) = if (args.isEmpty()) stringResource(id) else stringResource(id, *args)

@Composable
fun Say.text(): String {
    LocalConfiguration.current // another language: read again
    return on(LocalContext.current)
}

fun Say.on(context: Context): String = text ?: if (args.isEmpty()) context.getString(id)
    else context.getString(id, *args.map { if (it is Say) it.on(context) else it }.toTypedArray())
