package com.tunnathub.app.guard.core;

public final class PackageIdentity {
    public final String packageName;
    public final int uid;

    public PackageIdentity(String packageName, int uid) {
        this.packageName = packageName;
        this.uid = uid;
    }
}


