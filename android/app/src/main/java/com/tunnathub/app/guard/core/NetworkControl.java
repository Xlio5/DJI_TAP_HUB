package com.tunnathub.app.guard.core;

import java.util.Collection;

public interface NetworkControl {
    CommandResult setBlocked(Collection<Integer> uids, boolean blocked);
}


