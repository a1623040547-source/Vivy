package app.vivy.android

import android.widget.FrameLayout
import org.json.JSONObject

internal interface ApplicationSurface {
    fun screen(host: Main, source: JSONObject, trial: Boolean): ChatScreen
    fun splash(host: Main, parent: FrameLayout): FrameLayout
}
