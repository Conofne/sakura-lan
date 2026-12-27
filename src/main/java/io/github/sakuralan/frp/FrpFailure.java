package io.github.sakuralan.frp;

import java.io.IOException;

public final class FrpFailure extends IOException {
    public FrpFailure(String reason) {
        super(reason);
    }
}
