package des.c5inco.torph.plugins

import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.SlotInk
import des.c5inco.torph.compose.morphPlugin

public enum class SlotDirection { Up, Down }

/** Old text leaves one edge of its cell as the new text enters the other, without fading. */
public fun slot(direction: SlotDirection = SlotDirection.Up): MorphPlugin = slots.getValue(direction)

private val slots = SlotDirection.entries.associateWith { direction ->
    val sign = if (direction == SlotDirection.Up) 1f else -1f
    morphPlugin("slot", extends = standard(), key = direction) {
        runs {
            claim { _, _ -> true }
            enter(null)
            exit(null)
        }
        text {
            slot = SlotInk.Hard
            enter {
                val d = delta
                from(offsetX = d.x, offsetY = d.y, moverY = sign * cell.height)
            }
            exit {
                if (index < 0) {
                    discard()
                    return@exit
                }
                val d = delta
                to(offsetX = d.x, offsetY = d.y, moverY = -sign * cell.height)
            }
        }
    }
}
