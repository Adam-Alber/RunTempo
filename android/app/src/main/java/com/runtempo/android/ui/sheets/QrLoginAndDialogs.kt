package com.runtempo.android.ui.sheets

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.runtempo.android.model.QrLoginState
import com.runtempo.android.model.TrackItem
import com.runtempo.android.ui.components.AlbumArtwork
import com.runtempo.android.ui.components.SaltDivider
import com.runtempo.android.ui.components.SaltPillBadge
import com.runtempo.android.ui.theme.SaltTheme
import java.util.Locale

@Composable
fun QrLoginDialog(
    qrLogin: QrLoginState,
    onDismiss: () -> Unit,
    onRefreshQr: () -> Unit,
    onLoginCookie: (String) -> Unit
) {
    val colors = SaltTheme.colors
    var cookieExpanded by remember { mutableStateOf(false) }
    var cookieInput by remember { mutableStateOf("") }

    val statusLabel: String
    val statusColor: Color
    when (qrLogin.status.lowercase()) {
        "waiting", "scanned" -> {
            statusLabel = "等待扫码确认"
            statusColor = colors.accent
        }
        "confirming", "authorizing" -> {
            statusLabel = "请在手机上点击确认登录"
            statusColor = colors.warning
        }
        "expired" -> {
            statusLabel = "二维码已过期"
            statusColor = colors.error
        }
        "success" -> {
            statusLabel = "登录成功"
            statusColor = colors.success
        }
        "error" -> {
            statusLabel = "获取失败"
            statusColor = colors.error
        }
        else -> {
            statusLabel = "正在准备二维码"
            statusColor = colors.textSecondary
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            shape = RoundedCornerShape(24.dp),
            color = colors.cardElevated,
            border = BorderStroke(0.8.dp, colors.border),
            tonalElevation = 0.dp
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.accentSoft),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.QrCode2,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "网易云音乐登录",
                            color = colors.textPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "扫码同步歌单、每日推荐与无损音质",
                            color = colors.textTertiary,
                            fontSize = 12.sp
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            tint = colors.textSecondary
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                SaltPillBadge(
                    text = statusLabel,
                    color = statusColor,
                    backgroundColor = statusColor.copy(alpha = 0.14f)
                )

                Spacer(Modifier.height(14.dp))

                // Crisp white rounded frame for reliable QR scanning across Dark/OLED/Light themes
                Surface(
                    modifier = Modifier.size(216.dp),
                    shape = RoundedCornerShape(20.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, colors.border.copy(alpha = 0.5f))
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        val bmp = qrLogin.qrBitmap
                        when {
                            qrLogin.status.equals("success", ignoreCase = true) -> {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(16.dp)
                                ) {
                                    if (qrLogin.avatarUrl.isNotBlank()) {
                                        AlbumArtwork(
                                            model = qrLogin.avatarUrl,
                                            contentDescription = qrLogin.nickname,
                                            modifier = Modifier
                                                .size(64.dp)
                                                .clip(CircleShape),
                                            cornerRadius = 32.dp
                                        )
                                        Spacer(Modifier.height(10.dp))
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = colors.success,
                                            modifier = Modifier.size(56.dp)
                                        )
                                        Spacer(Modifier.height(8.dp))
                                    }
                                    Text(
                                        text = qrLogin.nickname.ifBlank { "欢迎回来" },
                                        color = Color(0xFF111827),
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            bmp != null -> {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "网易云登录二维码",
                                    modifier = Modifier
                                        .size(192.dp)
                                        .clip(RoundedCornerShape(10.dp)),
                                    contentScale = ContentScale.Fit
                                )
                                if (qrLogin.status.equals("expired", ignoreCase = true)) {
                                    Box(
                                        modifier = Modifier
                                            .matchParentSize()
                                            .background(Color.White.copy(alpha = 0.9f))
                                            .clickable(onClick = onRefreshQr),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Icon(
                                                imageVector = Icons.Rounded.Refresh,
                                                contentDescription = null,
                                                tint = Color(0xFF1F2937),
                                                modifier = Modifier.size(34.dp)
                                            )
                                            Spacer(Modifier.height(6.dp))
                                            Text(
                                                text = "点击刷新二维码",
                                                color = Color(0xFF1F2937),
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                }
                            }
                            qrLogin.status.equals("error", ignoreCase = true) -> {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.padding(20.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.WarningAmber,
                                        contentDescription = null,
                                        tint = colors.error,
                                        modifier = Modifier.size(38.dp)
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        text = qrLogin.message.ifBlank { "二维码获取失败" },
                                        color = Color(0xFF374151),
                                        fontSize = 12.sp,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                            else -> {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    CircularProgressIndicator(
                                        color = colors.accent,
                                        strokeWidth = 2.6.dp,
                                        modifier = Modifier.size(32.dp)
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        text = "加载二维码…",
                                        color = Color(0xFF6B7280),
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }

                if (qrLogin.message.isNotBlank() && !qrLogin.status.equals("error", ignoreCase = true)) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = qrLogin.message,
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onRefreshQr,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(0.8.dp, colors.border)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = colors.textPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "刷新二维码",
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.surfaceVariant,
                            contentColor = colors.textPrimary
                        )
                    ) {
                        Text(
                            text = "取消",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                SaltDivider()
                Spacer(Modifier.height(8.dp))

                // Expandable manual Cookie import section
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { cookieExpanded = !cookieExpanded }
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Cookie,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Cookie 手动导入",
                        color = colors.textSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = if (cookieExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = colors.textTertiary,
                        modifier = Modifier.size(18.dp)
                    )
                }

                AnimatedVisibility(
                    visible = cookieExpanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                    ) {
                        OutlinedTextField(
                            value = cookieInput,
                            onValueChange = { cookieInput = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = {
                                Text(
                                    text = "粘贴 MUSIC_U=... 或完整 Cookie",
                                    color = colors.textTertiary,
                                    fontSize = 12.sp
                                )
                            },
                            minLines = 2,
                            maxLines = 4,
                            shape = RoundedCornerShape(14.dp),
                            colors = saltTextFieldColors()
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                val trimmed = cookieInput.trim()
                                if (trimmed.isNotEmpty()) {
                                    onLoginCookie(trimmed)
                                }
                            },
                            enabled = cookieInput.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.accent,
                                contentColor = Color.White,
                                disabledContainerColor = colors.surfaceVariant,
                                disabledContentColor = colors.textTertiary
                            )
                        ) {
                            Text(
                                text = "使用 Cookie 登录",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TrackEditDialog(
    track: TrackItem,
    onDismiss: () -> Unit,
    onSave: (title: String, artist: String, album: String, bpm: Double?) -> Unit,
    onScaleBpm: (Double) -> Unit
) {
    val colors = SaltTheme.colors
    var title by remember(track.path) { mutableStateOf(track.title) }
    var artist by remember(track.path) { mutableStateOf(track.artist) }
    var album by remember(track.path) { mutableStateOf(track.album) }
    var bpmText by remember(track.path) {
        val initBpm = track.bpm ?: track.detectedBpm
        mutableStateOf(
            if (initBpm != null && initBpm > 0.0) {
                String.format(Locale.US, "%.1f", initBpm)
            } else {
                ""
            }
        )
    }

    val parsedBpm = bpmText.trim().toDoubleOrNull()
    val bpmInvalid = bpmText.isNotBlank() && (parsedBpm == null || parsedBpm <= 0.0 || parsedBpm > 400.0)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            shape = RoundedCornerShape(24.dp),
            color = colors.cardElevated,
            border = BorderStroke(0.8.dp, colors.border),
            tonalElevation = 0.dp
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 18.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.accentSoft),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "编辑歌曲信息 / BPM",
                            color = colors.textPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (track.sourceId == "netease") "网易云曲目（本地覆盖元数据）" else "本机音频",
                            color = colors.textTertiary,
                            fontSize = 12.sp
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            tint = colors.textSecondary
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("歌曲名称") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = saltTextFieldColors()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = artist,
                    onValueChange = { artist = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("艺术家") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = saltTextFieldColors()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = album,
                    onValueChange = { album = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("专辑") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = saltTextFieldColors()
                )
                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = bpmText,
                    onValueChange = { bpmText = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("曲目 BPM（节奏）") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Speed,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    isError = bpmInvalid,
                    supportingText = if (bpmInvalid) {
                        { Text("请输入 1 ~ 400 之间的数字", color = colors.error, fontSize = 11.sp) }
                    } else if (track.detectedBpm != null && track.detectedBpm > 0.0) {
                        {
                            Text(
                                text = "原始检测值：${String.format(Locale.US, "%.1f", track.detectedBpm)} BPM",
                                color = colors.textTertiary,
                                fontSize = 11.sp
                            )
                        }
                    } else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(14.dp),
                    colors = saltTextFieldColors()
                )

                Spacer(Modifier.height(8.dp))

                // Quick ×2 / ÷2 octave BPM buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "倍频校准",
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = {
                            val current = bpmText.trim().toDoubleOrNull() ?: track.bpm ?: track.detectedBpm
                            if (current != null && current > 0.0) {
                                bpmText = String.format(Locale.US, "%.1f", (current / 2.0).coerceAtLeast(30.0))
                            }
                            onScaleBpm(0.5)
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.8.dp, colors.border)
                    ) {
                        Text("÷2", color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = {
                            val current = bpmText.trim().toDoubleOrNull() ?: track.bpm ?: track.detectedBpm
                            if (current != null && current > 0.0) {
                                bpmText = String.format(Locale.US, "%.1f", (current * 2.0).coerceAtMost(320.0))
                            }
                            onScaleBpm(2.0)
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.8.dp, colors.border)
                    ) {
                        Text("×2", color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                Spacer(Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("取消", color = colors.textSecondary)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val finalBpm = if (bpmText.isBlank()) null else parsedBpm
                            onSave(
                                title.trim().ifBlank { track.title },
                                artist.trim().ifBlank { "未知艺术家" },
                                album.trim(),
                                finalBpm
                            )
                        },
                        enabled = !bpmInvalid && title.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            contentColor = Color.White,
                            disabledContainerColor = colors.surfaceVariant,
                            disabledContentColor = colors.textTertiary
                        )
                    ) {
                        Text("保存修改", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun saltTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = SaltTheme.colors.textPrimary,
    unfocusedTextColor = SaltTheme.colors.textPrimary,
    focusedBorderColor = SaltTheme.colors.accent,
    unfocusedBorderColor = SaltTheme.colors.border,
    focusedLabelColor = SaltTheme.colors.accent,
    unfocusedLabelColor = SaltTheme.colors.textSecondary,
    cursorColor = SaltTheme.colors.accent,
    focusedContainerColor = SaltTheme.colors.surface,
    unfocusedContainerColor = SaltTheme.colors.surface
)
