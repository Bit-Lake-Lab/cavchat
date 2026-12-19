package com.bitlakelab.cavchat.cavcode.remote

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.providers.cryptokit.CryptoKit

internal actual val remoteCryptoProvider: CryptographyProvider get() = CryptographyProvider.CryptoKit
