package com.example.hoppie.features.home.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.hoppie.R
import com.example.hoppie.core.theme.HoppiePurple
import com.example.hoppie.core.theme.HoppieWordmark
import com.example.hoppie.features.notifications.components.NotificationBellButton

@Composable
internal fun HomeHeader(
    unreadNotificationsCount: Int = 0,
    onNotifications: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = painterResource(R.drawable.hoppie_face),
                contentDescription = null,
                modifier = Modifier.size(54.dp),
                contentScale = ContentScale.Fit
            )
            Text(
                "HOPPIE",
                color = HoppiePurple,
                style = HoppieWordmark,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        NotificationBellButton(
            unreadCount = unreadNotificationsCount,
            onClick = onNotifications
        )
    }
}
