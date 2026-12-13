package io.github.milkychocolate.plugworldim.core.persistence;

import io.github.milkychocolate.plugworldim.core.im.SessionOutbox.Revocation;

public interface OutboxMapper {
    int insertRevocation(Revocation event);
    int insertUserRevocation(Revocation event);
}
