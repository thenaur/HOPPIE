
package com.example.hoppie.features.onboarding

import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.hoppie.R

@Composable
fun OnboardingScreen(
    onLoadingComplete: () -> Unit = {}
) {
    val progress = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = 1000,
                easing = LinearEasing
            )
        )

        onLoadingComplete()
    }

    val infiniteTransition = rememberInfiniteTransition(
        label = "HoppieAnimation"
    )

    val hopOffset by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = -3f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 150,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "HoppieBounce"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                brush = Brush.verticalGradient(
                    0.0f to Color(0xFFE5EFFB),
                    0.45f to Color.White,
                    0.55f to Color.White,
                    1.0f to Color(0xFFE5EFFB)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                painter = painterResource(
                    R.drawable.hoppie_text
                ),
                contentDescription = "Hoppie logo",
                modifier = Modifier.width(190.dp),
                contentScale = ContentScale.Fit
            )

            Spacer(modifier = Modifier.height(8.dp))

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(100.dp)
            ) {
                val bunnySize = 90.dp
                val mailboxSize = 65.dp
                val barHeight = 15.dp

                val totalGroupWidth = maxWidth * 0.78f

                val groupStart =
                    (maxWidth - totalGroupWidth) / 2

                val mailboxPosition =
                    groupStart + totalGroupWidth - mailboxSize

                val barEnd =
                    mailboxPosition + mailboxSize / 2

                val barWidth =
                    (barEnd - groupStart)
                        .coerceAtLeast(0.dp)

                val progressPosition =
                    groupStart + barWidth * progress.value

                val bunnyPosition =
                    progressPosition - bunnySize / 2

                val fillWidth =
                    barWidth * progress.value

                val barShape = RoundedCornerShape(50)

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .offset(
                            x = groupStart,
                            y = (-18).dp
                        )
                        .width(barWidth)
                        .height(barHeight)
                        .clip(barShape)
                        .background(Color(0xFFE8ECF8))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(fillWidth)
                            .background(
                                brush = Brush.horizontalGradient(
                                    colors = listOf(
                                        Color(0xFFA2B8FF),
                                        Color(0xFF8194EC),
                                        Color(0xFF6274D5)
                                    )
                                )
                            )
                    )

                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .border(
                                width = 2.dp,
                                color = Color(0xFF28346D),
                                shape = barShape
                            )
                    )
                }

                Image(
                    painter = painterResource(
                        R.drawable.hoppie_mail
                    ),
                    contentDescription = "Mailbox",
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .offset(
                            x = mailboxPosition,
                            y = (-5).dp
                        )
                        .size(mailboxSize),
                    contentScale = ContentScale.Fit
                )

                Image(
                    painter = painterResource(
                        R.drawable.hoppie_deliver
                    ),
                    contentDescription = "Hoppie delivering mail",
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .offset(
                            x = bunnyPosition,
                            y = if (progress.value < 1f) {
                                5.dp + hopOffset.dp
                            } else {
                                5.dp
                            }
                        )
                        .size(bunnySize),
                    contentScale = ContentScale.Fit
                )
            }
        }
    }
}

@Preview(
    showBackground = true,
    showSystemUi = true
)
@Composable
fun OnboardingScreenPreview() {
    OnboardingScreen()
}
