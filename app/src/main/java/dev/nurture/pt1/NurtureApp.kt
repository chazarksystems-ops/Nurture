package dev.nurture.pt1

import android.app.Application
import dev.nurture.pt1.life.Creature

class NurtureApp : Application() {
    lateinit var creature: Creature
        private set

    override fun onCreate() {
        super.onCreate()
        creature = Creature(this)
    }
}
