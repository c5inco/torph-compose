import des.c5inco.torph.compose.morphPlugin

// Compile as a consumer of torph-compose. Only the seven marked lines should fail receiver resolution.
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
