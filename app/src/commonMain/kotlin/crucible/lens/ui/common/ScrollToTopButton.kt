package crucible.lens.ui.common
import crucible.lens.ui.common.AppIcon
import crucible.lens.ui.common.AppIcons

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.size
import crucible.lens.ui.common.AppElevation
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Bottom list padding a [ScrollToTopButton] caller needs (as `LazyColumn`'s `contentPadding`) so
 * the button never sits on top of the last row — the button is 42dp with a 16dp margin, plus a
 * little buffer. Every list that shows this FAB should use this instead of a one-off literal, so
 * the value can't drift between screens.
 */
val ScrollToTopButtonClearance = 80.dp

/**
 * A floating action button that appears when scrolled down and scrolls back to top when clicked.
 * Round 42dp button with accent-colored icon on surface background.
 *
 * @param visible Whether the button should be shown
 * @param onClick Callback when the button is clicked
 * @param modifier Optional modifier
 */
@Composable
fun ScrollToTopButton(
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(EffectsDefaultSpring) + scaleIn(EffectsDefaultSpring),
        exit = fadeOut(EffectsDefaultSpring) + scaleOut(EffectsDefaultSpring),
        modifier = modifier
    ) {
        FloatingActionButton(
            onClick = onClick,
            modifier = Modifier.size(42.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
            // A tier below a standard FAB's Level3 resting elevation, matching this button's
            // smaller 42dp size and lower emphasis; pressed still steps up exactly one M3 level,
            // same as a standard FAB going Level3 -> Level4 on interaction.
            elevation = FloatingActionButtonDefaults.elevation(
                defaultElevation = AppElevation.Level2,
                pressedElevation = AppElevation.Level3
            )
        ) {
            AppIcon(AppIcons.ScrollToTop,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}
