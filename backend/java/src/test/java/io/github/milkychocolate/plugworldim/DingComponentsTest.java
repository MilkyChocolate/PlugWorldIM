package io.github.milkychocolate.plugworldim;

import io.github.milkychocolate.plugworldim.core.im.*;
import org.junit.jupiter.api.Test;

/** Includes the standalone regression checks in Maven verification. */
class DingComponentsTest {
    @Test void syncInput() throws Exception { SyncInputTest.main(new String[0]); }
    @Test void messages() { MessagesTest.main(new String[0]); }
    @Test void cursor() { SyncCursorTest.main(new String[0]); }
    @Test void revocationEvent() { SessionOutboxTest.main(new String[0]); }
    @Test void syncRequest() { SyncRequestTest.main(new String[0]); }
}
