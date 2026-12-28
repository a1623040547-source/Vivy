package app.vivy.android

/** Scope automatic reads to the task's initial origin, never a redirect or a later model-selected tab. */
internal class WebReadPolicy {
    private val first=mutableMapOf<String,String>()
    fun opened(job:String,origin:String){first.putIfAbsent(job,origin)}
    fun automatic(job:String,origin:String,enabled:Boolean,revoked:Boolean)=
        enabled && !revoked && origin.isNotEmpty() && first[job]==origin
    fun stop(job:String){first.remove(job)}
    fun clear(){first.clear()}
}

fun webReadPolicyCheck():Boolean {
    val policy=WebReadPolicy()
    val site="https://h5.ele.me"
    val other="https://example.org"
    policy.opened("a",site)
    policy.opened("a",other)
    check(policy.automatic("a",site,true,false))
    check(!policy.automatic("a",site,false,false))
    check(!policy.automatic("a",site,true,true))
    check(!policy.automatic("a",other,true,false))
    check(!policy.automatic("a","$site:8443",true,false))
    check(!policy.automatic("b",site,true,false))
    policy.stop("a")
    return !policy.automatic("a",site,true,false)
}
