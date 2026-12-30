package expo.modules.proengine

import android.location.Location

/** Where the phone is, if the person allowed to write it into photos. */
internal object Place { @Volatile var now: Location? = null }
