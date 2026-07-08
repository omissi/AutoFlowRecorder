package com.alomessi.autoflow

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.alomessi.autoflow.accessibility.AutoFlowAccessibilityService
import com.alomessi.autoflow.data.Macro
import com.alomessi.autoflow.data.MacroRepository
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AutoFlowApp() }
    }
}

data class LauncherApp(
    val label: String,
    val packageName: String
)

@Composable
fun AutoFlowApp() {
    val colors = darkColorScheme(
        primary = Color(0xFFFACC15),
        secondary = Color(0xFFEAB308),
        background = Color(0xFF0B0F17),
        surface = Color(0xFF111827),
        onPrimary = Color(0xFF111827),
        onSecondary = Color(0xFF111827),
        onBackground = Color.White,
        onSurface = Color.White
    )
    MaterialTheme(colorScheme = colors) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            HomeScreen()
        }
    }
}

@Composable
fun HomeScreen() {
    val context = LocalContext.current
    val repository = remember { MacroRepository(context) }
    val lifecycleOwner = LocalLifecycleOwner.current

    var macros by remember { mutableStateOf(repository.getAll()) }
    var macroName by remember { mutableStateOf("مهمة يومية") }
    var targetPackage by remember { mutableStateOf("") }
    var showPicker by remember { mutableStateOf(false) }
    var launcherApps by remember { mutableStateOf(emptyList<LauncherApp>()) }
    var overlayGranted by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var accessibilityGranted by remember { mutableStateOf(isAccessibilityServiceEnabled(context)) }

    fun refresh() {
        macros = repository.getAll()
        overlayGranted = Settings.canDrawOverlays(context)
        accessibilityGranted = isAccessibilityServiceEnabled(context)
    }

    LaunchedEffect(Unit) {
        launcherApps = loadLauncherApps(context)
        refresh()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0B0F17), Color(0xFF111827), Color(0xFF0B0F17))
                )
            )
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item { HeaderCard() }
            item {
                PermissionsCard(
                    accessibilityGranted = accessibilityGranted,
                    overlayGranted = overlayGranted,
                    onOpenAccessibility = { openAccessibilitySettings(context) },
                    onOpenOverlay = { openOverlaySettings(context) }
                )
            }
            item {
                RecorderCard(
                    macroName = macroName,
                    targetPackage = targetPackage,
                    onNameChange = { macroName = it },
                    onTargetPackageChange = { targetPackage = it },
                    onPickApp = { showPicker = true },
                    canRecord = accessibilityGranted && overlayGranted,
                    onStartRecording = {
                        val id = System.currentTimeMillis()
                        val intent = Intent(AutoFlowAccessibilityService.ACTION_START_RECORDING)
                            .setPackage(context.packageName)
                            .putExtra(AutoFlowAccessibilityService.EXTRA_MACRO_ID, id)
                            .putExtra(AutoFlowAccessibilityService.EXTRA_MACRO_NAME, macroName)
                            .putExtra(AutoFlowAccessibilityService.EXTRA_TARGET_PACKAGE, targetPackage.trim())
                        context.sendBroadcast(intent)
                    }
                )
            }
            item {
                Text(
                    text = "المهام المسجلة",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            if (macros.isEmpty()) {
                item { EmptyMacrosCard() }
            } else {
                items(macros, key = { it.id }) { macro ->
                    MacroItem(
                        macro = macro,
                        onRun = {
                            context.sendBroadcast(
                                Intent(AutoFlowAccessibilityService.ACTION_RUN_MACRO)
                                    .setPackage(context.packageName)
                                    .putExtra(AutoFlowAccessibilityService.EXTRA_MACRO_ID, macro.id)
                            )
                        },
                        onDelete = {
                            repository.delete(macro.id)
                            refresh()
                        }
                    )
                }
            }
            item { SafetyNotesCard() }
        }
    }

    if (showPicker) {
        AppPickerDialog(
            apps = launcherApps,
            onDismiss = { showPicker = false },
            onSelected = { app ->
                targetPackage = app.packageName
                macroName = app.label
                showPicker = false
            }
        )
    }
}

@Composable
fun HeaderCard() {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF111827)),
        shape = RoundedCornerShape(28.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .background(Color(0xFFFACC15), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text("AF", color = Color(0xFF111827), fontWeight = FontWeight.Black, fontSize = 22.sp)
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("AutoFlow Recorder", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Black)
                Text("تسجيل وتنفيذ حركات الهاتف للأعمال اليومية", color = Color(0xFFD1D5DB), fontSize = 14.sp)
            }
        }
    }
}

@Composable
fun PermissionsCard(
    accessibilityGranted: Boolean,
    overlayGranted: Boolean,
    onOpenAccessibility: () -> Unit,
    onOpenOverlay: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF182234)),
        shape = RoundedCornerShape(24.dp)
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("الأذونات المطلوبة", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            PermissionRow("Accessibility Service", accessibilityGranted)
            PermissionRow("الظهور فوق التطبيقات", overlayGranted)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onOpenAccessibility, modifier = Modifier.weight(1f)) {
                    Text("تفعيل Accessibility")
                }
                OutlinedButton(onClick = onOpenOverlay, modifier = Modifier.weight(1f)) {
                    Text("تفعيل Overlay")
                }
            }
        }
    }
}

@Composable
fun PermissionRow(title: String, granted: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(12.dp)
                .background(if (granted) Color(0xFF22C55E) else Color(0xFFEF4444), CircleShape)
        )
        Spacer(Modifier.width(10.dp))
        Text(title, color = Color.White, modifier = Modifier.weight(1f))
        Text(if (granted) "مفعل" else "غير مفعل", color = if (granted) Color(0xFF86EFAC) else Color(0xFFFCA5A5))
    }
}

@Composable
fun RecorderCard(
    macroName: String,
    targetPackage: String,
    onNameChange: (String) -> Unit,
    onTargetPackageChange: (String) -> Unit,
    onPickApp: () -> Unit,
    canRecord: Boolean,
    onStartRecording: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF111827)),
        shape = RoundedCornerShape(24.dp)
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("تسجيل مهمة جديدة", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            OutlinedTextField(
                value = macroName,
                onValueChange = onNameChange,
                label = { Text("اسم المهمة") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = targetPackage,
                onValueChange = onTargetPackageChange,
                label = { Text("Package Name للتطبيق المستهدف") },
                placeholder = { Text("مثال: com.android.settings") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onPickApp, modifier = Modifier.weight(1f)) {
                    Text("اختيار تطبيق")
                }
                Button(
                    onClick = onStartRecording,
                    enabled = canRecord,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFACC15), contentColor = Color(0xFF111827))
                ) {
                    Text("بدء التسجيل", fontWeight = FontWeight.Bold)
                }
            }
            if (!canRecord) {
                Text("فعّل الأذونات أولًا حتى يعمل التسجيل والتنفيذ.", color = Color(0xFFFCA5A5), fontSize = 13.sp)
            }
        }
    }
}

@Composable
fun MacroItem(macro: Macro, onRun: () -> Unit, onDelete: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF182234)),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(macro.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text(
                        macro.targetPackage.ifBlank { "بدون تطبيق محدد" },
                        color = Color(0xFFCBD5E1),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text("${macro.steps.size} خطوة", color = Color(0xFFFACC15), fontWeight = FontWeight.Bold)
            }
            Text(formatDate(macro.createdAt), color = Color(0xFF94A3B8), fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onRun,
                    enabled = macro.steps.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFACC15), contentColor = Color(0xFF111827))
                ) { Text("تنفيذ") }
                OutlinedButton(onClick = onDelete, modifier = Modifier.weight(1f)) { Text("حذف") }
            }
        }
    }
}

@Composable
fun EmptyMacrosCard() {
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF182234)), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("لا توجد مهام بعد", color = Color.White, fontWeight = FontWeight.Bold)
            Text("اختر التطبيق المستهدف، اضغط بدء التسجيل، نفذ خطواتك، ثم اضغط إيقاف وحفظ من الشريط العلوي.", color = Color(0xFFCBD5E1))
        }
    }
}

@Composable
fun SafetyNotesCard() {
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A)), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("ملاحظات تشغيل مهمة", color = Color.White, fontWeight = FontWeight.Bold)
            Text("• التطبيق يعمل محليًا ولا يستخدم الإنترنت.", color = Color(0xFFCBD5E1), fontSize = 13.sp)
            Text("• لا تسجل خطوات إدخال كلمات مرور أو بيانات حساسة.", color = Color(0xFFCBD5E1), fontSize = 13.sp)
            Text("• أثناء التسجيل يظهر شريط إيقاف وحفظ أعلى الشاشة.", color = Color(0xFFCBD5E1), fontSize = 13.sp)
        }
    }
}

@Composable
fun AppPickerDialog(apps: List<LauncherApp>, onDismiss: () -> Unit, onSelected: (LauncherApp) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("اختر التطبيق") },
        text = {
            LazyColumn(modifier = Modifier.height(420.dp)) {
                items(apps) { app ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelected(app) }
                            .padding(vertical = 12.dp)
                    ) {
                        Text(app.label, color = Color.White, fontWeight = FontWeight.Bold)
                        Text(app.packageName, color = Color(0xFFCBD5E1), fontSize = 12.sp)
                    }
                    Divider(color = Color(0xFF334155))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } }
    )
}

fun loadLauncherApps(context: Context): List<LauncherApp> {
    val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
    return context.packageManager.queryIntentActivities(intent, 0)
        .map { info ->
            LauncherApp(
                label = info.loadLabel(context.packageManager).toString(),
                packageName = info.activityInfo.packageName
            )
        }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase(Locale.getDefault()) }
}

fun isAccessibilityServiceEnabled(context: Context): Boolean {
    val expected = ComponentName(context, AutoFlowAccessibilityService::class.java).flattenToString()
    val enabled = Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1
    if (!enabled) return false
    val services = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        ?: return false
    return services.split(':').any { it.equals(expected, ignoreCase = true) }
}

fun openAccessibilitySettings(context: Context) {
    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

fun openOverlaySettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}")
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}

fun formatDate(time: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(time))
