package io.github.cwripley1.chadhello.shared

/** Made-up replies from ChadHello's server for screen tests. No real key is in them. */
object FakeServerReplies {
    /** The server holds both Botany keys. */
    fun everythingSetUp(server: FakeChadHelloServer) {
        server["GET /botany/keys"] = 200 to """{"plantnet":true,"claude":true}"""
    }

    /** Only the Pl@ntNet key, and Pl@ntNet's made-up answer for any photo: two species, with no reference photos. */
    fun plantNetOnly(server: FakeChadHelloServer) {
        everythingSetUp(server)
        server["GET /botany/keys"] = 200 to """{"plantnet":true,"claude":false}"""
        server["POST /botany/plantnet"] = 200 to """{"results":[
            {"score":0.92,"species":{"scientificNameWithoutAuthor":"Baileya multiradiata","commonNames":["Desert marigold"]},"images":[]},
            {"score":0.05,"species":{"scientificNameWithoutAuthor":"Encelia farinosa","commonNames":["Brittlebush"]},"images":[]}]}"""
    }

    /** A new account: the server holds no keys yet. */
    fun nothingSetUp(server: FakeChadHelloServer) {
        server["GET /botany/keys"] = 200 to """{"plantnet":false,"claude":false}"""
    }

    /** The server answers every request with an error. */
    fun broken(server: FakeChadHelloServer) {
        server["GET /botany/keys"] = 503 to "{}"
    }
}
