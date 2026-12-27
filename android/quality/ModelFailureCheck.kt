package app.vivy.android

fun modelRetryPolicyCheck(): Boolean =
    !ModelFailure("protocol").temporary() &&
        !ModelFailure.classify(org.json.JSONException("invalid")).temporary() &&
        !ModelFailure.classify(java.nio.charset.MalformedInputException(1)).temporary() &&
        ModelFailure.classify(java.net.SocketTimeoutException()).temporary() &&
        ModelFailure.service(429, "", "1").temporary() &&
        ModelFailure("incomplete_stream").temporary()
