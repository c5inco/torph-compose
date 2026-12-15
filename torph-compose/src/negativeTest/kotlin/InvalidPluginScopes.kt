import des.c5inco.torph.compose.morphPlugin

// Each marked line must fail with DSL_SCOPE_VIOLATION. See CONTRIBUTING.md.
private val invalid = morphPlugin("invalid") {
    text {
        letters = true // plugin
        enter {
            exit { } // hook builder
            from {
                offsetX = delta.x + em
                pass() // track
            }
            keyframes {
                slide() // track
                at(0f) { at(1f, alpha = 1f) } // keyframes
            }
        }
    }
    decorate { enter { persist { } } } // decoration builder
    runs { enter { exit(null) } } // run builder
}
