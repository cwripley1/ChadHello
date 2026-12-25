package io.github.cwripley1.chadhello.shared

/** Made-up replies from ChadHello's server for screen tests. No real bank, account or key is in them. */
object FakeServerReplies {
    const val BANK_NAME = "First Platypus Bank"

    /** The server holds both Botany keys, and fake (Sandbox) Plaid keys with one fake bank. */
    fun everythingSetUp(server: FakeChadHelloServer) {
        server["GET /botany/keys"] = 200 to """{"plantnet":true,"claude":true}"""
        server["GET /plaid/keys"] = 200 to """{"sandbox":true}"""
        server["GET /plaid/banks"] = 200 to """{"banks":[{"id":"b1","name":"$BANK_NAME","environment":"sandbox"}],"unfinished":[],"expired":[]}"""
        server["GET /plaid/banks/b1"] = 200 to """{
            "accounts":[
                {"account_id":"a1","name":"Checking","mask":"0000","type":"depository","balances":{"current":1250.5,"iso_currency_code":"USD"}},
                {"account_id":"a2","name":"Savings","mask":"1111","type":"depository","balances":{"current":4000,"iso_currency_code":"USD"}}],
            "transactions":[{"transaction_id":"t1","account_id":"a1","date":"2026-12-01","name":"Coffee","amount":4.5,"iso_currency_code":"USD","pending":false}],
            "holdings":[],"securities":[],"errors":[],"needsSignIn":false}"""
        server["GET /plaid/real-links"] = 200 to """{"used":0}"""
    }

    /** Like [everythingSetUp], but the fake bank also has a credit card with money owed, and wants a new sign-in when [signIn] is true. */
    fun bankWithCard(server: FakeChadHelloServer, signIn: Boolean = false) {
        everythingSetUp(server)
        server["GET /plaid/banks/b1"] = 200 to """{
            "accounts":[
                {"account_id":"a1","name":"Checking","mask":"0000","type":"depository","subtype":"checking","balances":{"current":8120.5,"iso_currency_code":"USD"}},
                {"account_id":"a2","name":"Savings","mask":"1111","type":"depository","subtype":"savings","balances":{"current":5600,"iso_currency_code":"USD"}},
                {"account_id":"a3","name":"Credit card","mask":"3333","type":"credit","subtype":"credit card","balances":{"current":1240.3,"limit":5000,"iso_currency_code":"USD"}}],
            "transactions":[],"holdings":[],"securities":[],"errors":[],"needsSignIn":$signIn}"""
    }

    /** Like [bankWithCard], plus an IRA with two funds and cash, and a checking account with two transactions. */
    fun bankWithInvestments(server: FakeChadHelloServer) {
        everythingSetUp(server)
        server["GET /plaid/banks/b1"] = 200 to """{
            "accounts":[
                {"account_id":"a1","name":"Checking","mask":"0000","type":"depository","subtype":"checking","balances":{"current":8120.5,"iso_currency_code":"USD"}},
                {"account_id":"a3","name":"Credit card","mask":"3333","type":"credit","subtype":"credit card","balances":{"current":1240.3,"iso_currency_code":"USD"}},
                {"account_id":"a4","name":"IRA","mask":"4444","type":"investment","subtype":"ira","balances":{"current":27410.1,"iso_currency_code":"USD"}}],
            "transactions":[
                {"transaction_id":"t1","account_id":"a1","date":"2026-12-01","name":"Coffee","amount":4.5,"iso_currency_code":"USD","pending":false},
                {"transaction_id":"t2","account_id":"a1","date":"2026-12-03","name":"Paycheck","amount":-2500,"iso_currency_code":"USD","pending":true}],
            "holdings":[
                {"account_id":"a4","security_id":"s1","quantity":52,"institution_value":15080,"cost_basis":12940,"iso_currency_code":"USD"},
                {"account_id":"a4","security_id":"s2","quantity":80,"institution_value":5800,"cost_basis":5920,"iso_currency_code":"USD"},
                {"account_id":"a4","security_id":"s3","quantity":6530.1,"institution_value":6530.1,"cost_basis":6530.1,"iso_currency_code":"USD"}],
            "securities":[
                {"security_id":"s1","name":"Total stock market ETF","ticker_symbol":"VTI","type":"etf"},
                {"security_id":"s2","name":"Total bond market ETF","ticker_symbol":"BND","type":"etf"},
                {"security_id":"s3","name":"Cash","ticker_symbol":"","type":"cash"}],
            "errors":[],"needsSignIn":false}"""
    }

    /** Only the Pl@ntNet key, and Pl@ntNet's made-up answer for any photo: two species, with no reference photos. */
    fun plantNetOnly(server: FakeChadHelloServer) {
        everythingSetUp(server)
        server["GET /botany/keys"] = 200 to """{"plantnet":true,"claude":false}"""
        server["POST /botany/plantnet"] = 200 to """{"results":[
            {"score":0.92,"species":{"scientificNameWithoutAuthor":"Baileya multiradiata","commonNames":["Desert marigold"]},"images":[]},
            {"score":0.05,"species":{"scientificNameWithoutAuthor":"Encelia farinosa","commonNames":["Brittlebush"]},"images":[]}]}"""
    }

    /** A new account: the server holds no keys and no banks yet. */
    fun nothingSetUp(server: FakeChadHelloServer) {
        server["GET /botany/keys"] = 200 to """{"plantnet":false,"claude":false}"""
        server["GET /plaid/keys"] = 200 to """{}"""
        server["GET /plaid/banks"] = 200 to """{"banks":[],"unfinished":[],"expired":[]}"""
        server["GET /plaid/real-links"] = 200 to """{"used":0}"""
    }

    /** The server answers every request with an error. */
    fun broken(server: FakeChadHelloServer) {
        for (route in listOf("GET /botany/keys", "GET /plaid/keys", "GET /plaid/banks", "GET /plaid/real-links")) server[route] = 503 to "{}"
    }
}
