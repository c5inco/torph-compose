package des.c5inco.torph.plugins

import androidx.compose.animation.core.CubicBezierEasing
import des.c5inco.torph.compose.MorphEase
import des.c5inco.torph.compose.MorphEasings

// CSS's named curves, as the upstream plugins use them.
internal val Linear: MorphEase = MorphEase.Curve(MorphEasings.Linear)
internal val EaseIn: MorphEase = MorphEase.Curve(CubicBezierEasing(0.42f, 0f, 1f, 1f))
internal val EaseOut: MorphEase = MorphEase.Curve(CubicBezierEasing(0f, 0f, 0.58f, 1f))
internal val EaseInOut: MorphEase = MorphEase.Curve(CubicBezierEasing(0.42f, 0f, 0.58f, 1f))
