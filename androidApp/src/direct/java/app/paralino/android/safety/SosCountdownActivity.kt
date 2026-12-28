package app.paralino.android.safety

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.android.safety.SosReason
import org.koin.core.context.GlobalContext

/**
 * Full-screen crash countdown — launched from the SOS alarm notification's
 * full-screen intent, so it appears over any app and on the lock screen.
 * Shows the seconds left and the I'm OK escape; if it expires, SafetyManager
 * escalates and this finishes.
 */
class SosCountdownActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val safetyManager = GlobalContext.get().get<ISafetyManager>()

        setContent {
            val countdown by safetyManager.countdownState.collectAsState()

            // countdown gone (cancelled or escalated+reset) → we're done here
            androidx.compose.runtime.LaunchedEffect(countdown) {
                if (countdown == null) finish()
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF1a1a1a))
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = when (countdown?.reason) {
                        SosReason.CRASH -> if (countdown?.severity == "severe") "Possible severe crash detected" else "Possible crash detected"
                        else -> "SOS triggered"
                    },
                    color = Color(0xFFD14B28),
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(24.dp))
                Text(
                    text = "${countdown?.secondsLeft ?: 0}",
                    color = Color.White,
                    fontSize = 96.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "SOS will be sent to your group",
                    color = Color(0xFFBBBBBB),
                    fontSize = 16.sp
                )
                Spacer(modifier = Modifier.height(48.dp))
                Button(
                    onClick = {
                        safetyManager.cancelCountdown()
                        finish()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(72.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(
                        text = "I'm OK",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
