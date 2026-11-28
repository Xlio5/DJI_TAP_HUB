package com.tunnathub.app.guard.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

public final class DjiUidSetTest {
    @Test
    public void alwaysIncludesRootAndSystemAndDeduplicatesDjiPackages() {
        List<PackageIdentity> packages = Arrays.asList(
                new PackageIdentity("com.dji.agrasx", 10110),
                new PackageIdentity("com.dji.rcguard", 10118),
                new PackageIdentity("com.example.other", 10119),
                new PackageIdentity("com.dji.shared", 10110));

        assertEquals(new TreeSet<>(Arrays.asList(0, 1000, 10110, 10118)),
                PackageDjiUidResolver.collect(packages));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsNegativePackageUid() {
        PackageDjiUidResolver.collect(Collections.singletonList(
                new PackageIdentity("com.dji.bad", -1)));
    }
}


