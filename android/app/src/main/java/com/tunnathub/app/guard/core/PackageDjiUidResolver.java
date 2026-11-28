package com.tunnathub.app.guard.core;

import android.content.Context;
import android.content.pm.ApplicationInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.SortedSet;
import java.util.TreeSet;

public final class PackageDjiUidResolver implements DjiUidResolver {
    private static final String DJI_PREFIX = "com.dji.";

    private final Context context;

    public PackageDjiUidResolver(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public SortedSet<Integer> resolveUids() {
        List<PackageIdentity> identities = new ArrayList<>();
        for (ApplicationInfo info
                : context.getPackageManager().getInstalledApplications(0)) {
            identities.add(new PackageIdentity(info.packageName, info.uid));
        }
        return collect(identities);
    }

    static SortedSet<Integer> collect(Iterable<PackageIdentity> packages) {
        TreeSet<Integer> uids = new TreeSet<>();
        uids.add(0);
        uids.add(1000);
        for (PackageIdentity identity : packages) {
            if (identity.uid < 0) {
                throw new IllegalArgumentException("Invalid package UID: " + identity.uid);
            }
            if (identity.packageName != null && identity.packageName.startsWith(DJI_PREFIX)) {
                uids.add(identity.uid);
            }
        }
        return Collections.unmodifiableSortedSet(uids);
    }
}


