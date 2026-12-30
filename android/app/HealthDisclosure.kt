package app.vivy.android

/** Android Health Connect's permission usage link. Never opens the chat or queries health data. */
class HealthDisclosure : android.app.Activity() {
    override fun onCreate(state:android.os.Bundle?) {
        super.onCreate(state)
        title=getString(R.string.vi_steps_title)
        val pad=(24*resources.displayMetrics.density).toInt()
        setContentView(android.widget.ScrollView(this).apply {
            setOnApplyWindowInsetsListener { view,insets ->
                val bars=insets.getInsets(android.view.WindowInsets.Type.systemBars())
                view.setPadding(pad+bars.left,pad+bars.top,pad+bars.right,pad+bars.bottom)
                insets
            }
            addView(android.widget.TextView(context).apply {
                textSize=18f
                setText(R.string.vi_steps_privacy)
            })
        })
    }
}
