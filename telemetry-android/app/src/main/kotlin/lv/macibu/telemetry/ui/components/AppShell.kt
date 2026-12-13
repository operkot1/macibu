package lv.macibu.telemetry.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lv.macibu.telemetry.ui.theme.C

data class NavItem(val key: String, val label: String, val icon: ImageVector)

/**
 * App frame for signed-in screens. Tablet/head unit (≥ 600 dp wide): navigation rail on the left;
 * phone portrait: bottom bar. Content gets the remaining space; screens never draw their own nav.
 */
@Composable
fun AppShell(
    items: List<NavItem>, selected: String, onSelect: (String) -> Unit,
    userName: String, roleLabel: String, onLogout: () -> Unit,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(C.Bg)) {
        if (maxWidth >= 600.dp) {
            Row(Modifier.fillMaxSize()) {
                Rail(items, selected, onSelect, userName, roleLabel, onLogout)
                Box(Modifier.weight(1f).fillMaxHeight()) { content() }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                BottomBar(items, selected, onSelect)
            }
        }
    }
}

@Composable
private fun Rail(items: List<NavItem>, selected: String, onSelect: (String) -> Unit, userName: String, roleLabel: String, onLogout: () -> Unit) {
    Column(
        Modifier.width(96.dp).fillMaxHeight().background(C.Surface).padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(48.dp).background(C.Surface2, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Speed, "Driving School Telemetry", tint = C.Accent, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.height(24.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            items.forEach { RailItem(it, it.key == selected) { onSelect(it.key) } }
        }
        Spacer(Modifier.weight(1f))
        Avatar(userName, 40.dp)
        Text(roleLabel, color = C.Faint, fontSize = 11.sp, textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.padding(top = 4.dp, start = 4.dp, end = 4.dp))
        IconButton(onClick = onLogout, modifier = Modifier.padding(top = 4.dp).size(48.dp)) {
            Icon(Icons.AutoMirrored.Filled.Logout, "Sign out", tint = C.Muted)
        }
    }
}

@Composable
private fun RailItem(item: NavItem, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.width(84.dp).clickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.width(60.dp).height(36.dp).background(if (selected) C.AccentSoft else C.Surface, RoundedCornerShape(50)),
            contentAlignment = Alignment.Center,
        ) { Icon(item.icon, null, tint = if (selected) C.Accent else C.Muted, modifier = Modifier.size(24.dp)) }
        Text(
            item.label, fontSize = 12.sp, maxLines = 1, textAlign = TextAlign.Center,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = if (selected) C.Text else C.Muted,
        )
    }
}

@Composable
private fun BottomBar(items: List<NavItem>, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().background(C.Surface).padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        items.forEach { item ->
            val sel = item.key == selected
            Column(
                Modifier.weight(1f).clickable { onSelect(item.key) }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Box(Modifier.width(56.dp).height(30.dp).background(if (sel) C.AccentSoft else C.Surface, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(item.icon, null, tint = if (sel) C.Accent else C.Muted, modifier = Modifier.size(22.dp))
                }
                Text(item.label, fontSize = 11.sp, color = if (sel) C.Text else C.Muted, maxLines = 1)
            }
        }
    }
}
