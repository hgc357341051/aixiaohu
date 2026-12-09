package com.aixiaohuadb.ui.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aixiaohuadb.ui.common.IconCircle
import com.aixiaohuadb.ui.common.PrimaryButton
import com.aixiaohuadb.ui.common.SecondaryButton
import com.aixiaohuadb.ui.common.WarningCard
import com.aixiaohuadb.ui.theme.Bg
import com.aixiaohuadb.ui.theme.Brand
import com.aixiaohuadb.ui.theme.BrandSoft
import com.aixiaohuadb.ui.theme.CardShape
import com.aixiaohuadb.ui.theme.LgShape
import com.aixiaohuadb.ui.theme.Muted
import com.aixiaohuadb.ui.theme.Panel
import com.aixiaohuadb.ui.theme.PanelInk
import com.aixiaohuadb.ui.theme.PanelMuted
import com.aixiaohuadb.ui.theme.Spacing
import com.aixiaohuadb.ui.theme.StWindow

/**
 * 首次打开引导：只讲现行产品真相（短指令→宏、录制、回放），不推销声纹/槽位。
 */
@Composable
fun OnboardingScreen(onNext: () -> Unit, onSkip: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
            .verticalScroll(rememberScrollState()),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .padding(Spacing.lg)
                .background(Panel, LgShape),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "XIAOHU",
                    style = MaterialTheme.typography.labelSmall,
                    color = Brand,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(Spacing.xs))
                Text("\u5C0F\u80E1", style = MaterialTheme.typography.displayMedium, color = PanelInk)
                Text(
                    "\u8BF4\u77ED\u6307\u4EE4\u8DD1\u5B8F\u00B7\u80FD\u5F55\u80FD\u6539\u80FD\u56DE\u653E",
                    style = MaterialTheme.typography.bodySmall,
                    color = PanelMuted,
                )
                Spacer(Modifier.height(Spacing.lg))
                Box(contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(88.dp)
                            .background(StWindow.copy(alpha = 0.12f), CircleShape),
                    )
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .background(BrandSoft, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Mic,
                            contentDescription = null,
                            tint = Brand,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
            }
        }
        Column(modifier = Modifier.padding(Spacing.lg)) {
            Surface(
                shape = CardShape,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(Spacing.lg)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconCircle(
                            icon = Icons.Filled.GraphicEq,
                            tint = Brand,
                            container = BrandSoft,
                            size = 32.dp,
                        )
                        Spacer(Modifier.width(Spacing.sm))
                        Text(
                            "\u4F60\u4F1A\u7528\u5230\u4EC0\u4E48",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    FeatureLine(
                        icon = Icons.Filled.Mic,
                        title = "\u5F00\u542C\u00B7\u8BF4\u6CD5\u89E6\u53D1\u5B8F",
                        desc = "\u4E3A\u6BCF\u6761\u5B8F\u8BBE\u4E00\u53E5\u8BF4\u6CD5\uff1b\u7AEF\u4FA7\u8BC6\u522B\uff0c\u97F3\u9891\u4E0D\u4E0A\u4F20",
                    )
                    FeatureLine(
                        icon = Icons.Filled.RadioButtonChecked,
                        title = "\u5F55\u5236\u5B8F\u00B7\u6E38\u620F\u5185 Orb",
                        desc = "\u5012\u8BA1\u65F6\u540E\u91C7\u96C6\u64CD\u4F5C\uff1bOrb \u63D0\u4F9B\u542C/\u5F55/\u8DD1/\u56DE App",
                    )
                    FeatureLine(
                        icon = Icons.Filled.TouchApp,
                        title = "\u65E0\u969C\u788D\u56DE\u653E\u00B7ADB \u53EF\u9009",
                        desc = "\u9ED8\u8BA4\u65E0\u969C\u788D\u53EF\u7528\uff1b\u65E0\u7EBF ADB \u4EC5\u4F5C\u589E\u5F3A\u6CE8\u5165",
                    )
                    FeatureLine(
                        icon = Icons.Filled.PhoneAndroid,
                        title = "\u4EC5\u9650\u81EA\u7528\u6D4B\u8BD5",
                        desc = "\u4E0D\u53D1\u5E03\u5E02\u573A\u3001\u4E0D\u725F\u5229\uff1b\u98CE\u9669\u81EA\u62C5",
                    )
                }
            }
            Spacer(Modifier.height(Spacing.md))
            WarningCard(
                "\u4EE3\u64CD\u4F5C\u98CE\u9669\uff1a\u6A21\u62DF\u70B9\u51FB\u53EF\u80FD\u8FDD\u53CD\u6E38\u620F\u534F\u8BAE\u5BFC\u81F4\u5C01\u53F7\u3002" +
                    "\u4EC5\u9650\u81EA\u6709\u8BBE\u5907\u4E0E\u6D4B\u8BD5\u8D26\u53F7\u3001\u5B66\u4E60\u7814\u7A76\u4F7F\u7528\u3002",
            )
            PrimaryButton(text = "\u4E0B\u4E00\u6B65\u00B7\u6388\u6743\u51C6\u5907", onClick = onNext)
            Spacer(Modifier.height(Spacing.sm))
            SecondaryButton(text = "\u5148\u8FDB\u5165\uFF0C\u7A0D\u540E\u518D\u6388\u6743", onClick = onSkip)
        }
    }
}

@Composable
private fun FeatureLine(icon: ImageVector, title: String, desc: String) {
    Row(
        modifier = Modifier.padding(top = Spacing.md),
        verticalAlignment = Alignment.Top,
    ) {
        IconCircle(
            icon = icon,
            tint = Brand,
            container = BrandSoft,
            size = 30.dp,
        )
        Spacer(Modifier.width(Spacing.sm))
        Column {
            Text(title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            Text(desc, style = MaterialTheme.typography.labelSmall, color = Muted)
        }
    }
}
