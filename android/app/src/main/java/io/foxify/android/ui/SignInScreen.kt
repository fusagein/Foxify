/*
 * Foxify — a client for the Firefox VPN network.
 * Copyright (C) 2026 fusagein
 *
 * This program is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software Foundation,
 * either version 3 of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with this
 * program. If not, see <https://www.gnu.org/licenses/>.
 */

package io.foxify.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Sign-in, for a real Firefox Account.
 *
 * Two steps, exactly as Mozilla defines them: password first, then the verification code
 * if the account has two-step authentication. The password never leaves the device in
 * clear — it is stretched locally into the authPW Firefox Accounts expects.
 */
@Composable
fun SignInScreen(
    state: UiState,
    onSignIn: (String, String) -> Unit,
    onVerify: (String) -> Unit,
    onCancelCode: () -> Unit
) {
    var email by remember { mutableStateOf(state.account.email) }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Fx.Page)
            .padding(top = 8.dp, bottom = 24.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(Tabler.Lock, Fx.AccentSoft, Fx.AccentTint, size = 34.dp)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    if (state.needsCode) "Check your code" else "Sign in",
                    style = FxType.H2.copy(fontSize = 17.sp)
                )
                Text(
                    if (state.needsCode) "One more step to finish" else "Use the account your VPN plan runs on",
                    style = FxType.Dim
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        if (!state.needsCode) {
            Field(
                label = "Email",
                value = email,
                onChange = { email = it },
                placeholder = "you@example.com",
                keyboard = KeyboardType.Email,
                ime = ImeAction.Next
            )
            Spacer(Modifier.height(10.dp))
            Field(
                label = "Password",
                value = password,
                onChange = { password = it },
                placeholder = "Firefox Account password",
                keyboard = KeyboardType.Password,
                ime = ImeAction.Done,
                secret = true
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Two-step authentication is supported: if it is on, Mozilla asks for a code next.",
                style = FxType.Dim.copy(fontSize = 10.5.sp, lineHeight = 15.sp)
            )
            Spacer(Modifier.height(16.dp))
            PrimaryButton(
                if (state.signingIn) "Signing in…" else "Continue",
                onClick = { onSignIn(email, password) },
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.signingIn && email.isNotBlank() && password.isNotEmpty()
            )
            if (!state.signingIn && (email.isBlank() || password.isEmpty())) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Enter your email and password to continue.",
                    style = FxType.Dim.copy(fontSize = 10.5.sp)
                )
            }
        } else {
            Text(
                if (state.codeMethod == "totp")
                    "Open your authenticator and enter the current six-digit code."
                else "Mozilla sent a six-digit code to ${state.account.email.ifEmpty { "your email" }}.",
                style = FxType.Dim.copy(lineHeight = 17.sp)
            )
            Spacer(Modifier.height(12.dp))
            Field(
                label = "Code",
                value = code,
                onChange = { code = it.filter(Char::isDigit).take(6) },
                placeholder = "000000",
                keyboard = KeyboardType.Number,
                ime = ImeAction.Done
            )
            Spacer(Modifier.height(14.dp))
            PrimaryButton(
                if (state.signingIn) "Checking…" else "Verify",
                onClick = { onVerify(code) },
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.signingIn && code.length >= 4
            )
            Spacer(Modifier.height(8.dp))
            GhostButton("Back", onCancelCode, Modifier.fillMaxWidth())
        }

        if (state.signInError.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            NoticeCard(Tabler.AlertTriangle, "", state.signInError, Fx.Err)
        }

        Spacer(Modifier.height(20.dp))
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(Fx.LineSoft))
        Spacer(Modifier.height(16.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            TablerIcon(Tabler.Info, size = 14.dp, tint = Fx.Text3)
            Spacer(Modifier.width(8.dp))
            Text(
                "Foxify talks to Firefox Accounts directly. Your password is never sent anywhere.",
                style = FxType.Dim.copy(lineHeight = 15.sp)
            )
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    keyboard: KeyboardType,
    ime: ImeAction,
    secret: Boolean = false
) {
    // A masked field that cannot be read back is a field you cannot check for a typo, and
    // a typo here costs a failed sign-in with no useful message. The toggle is per field
    // and starts hidden, so it never weakens the default.
    var revealed by remember { mutableStateOf(false) }
    val hidden = secret && !revealed

    Column {
        Text(label.uppercase(), style = FxType.Caps)
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .height(46.dp)
                .clip(RoundedCornerShape(Fx.RSm))
                .background(Fx.Inset)
                .border(1.dp, Fx.Line, RoundedCornerShape(Fx.RSm))
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(placeholder, style = FxType.Dim.copy(fontSize = 13.sp))
                BasicTextField(
                    value = value,
                    onValueChange = onChange,
                    singleLine = true,
                    textStyle = FxType.Body.copy(fontSize = 13.5.sp),
                    cursorBrush = SolidColor(Fx.Accent),
                    visualTransformation = if (hidden) PasswordVisualTransformation() else
                        androidx.compose.ui.text.input.VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ime),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (secret) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(Fx.RSm))
                        .clickable { revealed = !revealed },
                    contentAlignment = Alignment.Center
                ) {
                    TablerIcon(
                        if (revealed) Tabler.EyeOff else Tabler.Eye,
                        size = 17.dp,
                        tint = if (revealed) Fx.AccentSoft else Fx.Text3
                    )
                }
            }
        }
    }
}

/** Used by Settings to describe the signed-in account. */
@Composable
fun AccountCard(
    email: String,
    plan: String,
    uid: String,
    onSignOut: () -> Unit
) {
    Surface(Modifier.fillMaxWidth(), color = Fx.Surface, radius = Fx.RMd) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .height(34.dp)
                        .width(34.dp)
                        .clip(RoundedCornerShape(17.dp))
                        .background(Fx.AccentTint)
                        .border(1.dp, Fx.AccentDeep.copy(alpha = 0.5f), RoundedCornerShape(17.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        email.take(1).uppercase().ifEmpty { "F" },
                        style = FxType.Body.copy(fontSize = 14.sp, color = Fx.AccentSoft)
                    )
                }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Text(email.ifEmpty { "Not signed in" }, style = FxType.Body.copy(fontSize = 13.5.sp))
                    Spacer(Modifier.height(2.dp))
                    Text(plan, style = FxType.Dim)
                }
                GhostButton("Sign out", onSignOut, tone = Fx.Err)
            }
            if (uid.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("Account ${uid.take(12)}…", style = FxType.Dim.copy(fontSize = 10.sp))
            }
        }
    }
}
