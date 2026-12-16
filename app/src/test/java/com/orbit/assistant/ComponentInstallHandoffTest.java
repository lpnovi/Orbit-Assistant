package com.orbit.assistant;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPackageManager;

import java.io.File;
import java.io.FileOutputStream;

/**
 * The last step of installing the Orbit Local component: handing a verified APK to Android.
 *
 * <p>Everything before this point was already proven by Beta 1's tests — the download, the
 * checksum, the package, the version, the signer, the certificate. What was not covered was the
 * handoff itself, and that is exactly where the device failed. These tests drive the real
 * {@link OrbitLocalInstaller#launchInstaller} through a Robolectric Activity and assert the Intent
 * Android actually receives.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {29, 35})
public final class ComponentInstallHandoffTest {

    private Activity activity;
    private Context context;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        OrbitLocalInstaller.cleanup(context);
        // Robolectric installs no package installer by default; Android always has one. Register
        // it the way the platform's installer declares itself - an intent filter for viewing an
        // APK from a content: URI - so it answers for the real FileProvider URI. (Registering one
        // exact Intent only matches that exact data URI, which no real handoff ever uses.)
        ComponentName installer = new ComponentName("com.android.packageinstaller",
                "com.android.packageinstaller.InstallStart");
        IntentFilter filter = new IntentFilter(Intent.ACTION_VIEW);
        filter.addCategory(Intent.CATEGORY_DEFAULT);
        filter.addDataScheme(ContentResolver.SCHEME_CONTENT);
        try {
            filter.addDataType(OrbitLocalInstaller.APK_MIME_TYPE);
        } catch (IntentFilter.MalformedMimeTypeException e) {
            throw new AssertionError(e);
        }
        ShadowPackageManager packages = shadowOf(context.getPackageManager());
        packages.addActivityIfNotPresent(installer);
        packages.addIntentFilterForActivity(installer, filter);
    }

    private File componentApk(String name) throws Exception {
        File apk = new File(OrbitLocalInstaller.componentDirectory(context), name);
        try (FileOutputStream out = new FileOutputStream(apk)) {
            out.write(new byte[]{0x50, 0x4b, 0x03, 0x04});
        }
        return apk;
    }

    // ---- how far the handoff gets ---------------------------------------------------------------------

    /**
     * A verified component in the right place gets past every check Orbit controls, and reaches
     * Android's installer as the exact Intent the platform expects.
     *
     * <p>Where the JVM's file separator is {@code '/'} (Linux, macOS, and Android itself),
     * FileProvider resolves the component's URI here exactly as on a phone, so the whole handoff
     * runs and the started Intent is checked. On Windows it cannot: androidx FileProvider decides
     * whether a file is under a root with {@code path.startsWith(root + '/')}, and a Windows
     * canonical path uses {@code '\'}, so no root ever matches in a JVM test there - including the
     * {@code updates/} path that has installed Orbit's own updates for many releases on real
     * hardware. Only there is a failure at exactly the FileProvider stage accepted. The
     * configuration FileProvider depends on is also asserted platform-independently by
     * {@link FileProviderPathsTest#everyDirectoryOrbitSharesIsUnderADeclaredRoot}.
     */
    @Test public void aVerifiedComponentPassesEveryCheckOrbitControls() throws Exception {
        File apk = componentApk(OrbitLocalInstaller.assetName());
        try {
            OrbitLocalInstaller.launchInstaller(activity, apk);
        } catch (Exception e) {
            if (File.separatorChar == '/') {
                fail("a correctly placed component must reach Android's installer where "
                        + "FileProvider can resolve it, but the handoff failed: " + e.getMessage());
            }
            assertEquals("a correctly placed component must never be refused by Orbit's own "
                            + "checks; it may only fail at the platform handoff",
                    OrbitLocalInstaller.InstallStage.FILEPROVIDER_URI.message, e.getMessage());
            return;
        }

        Intent started = shadowOf(activity).getNextStartedActivity();
        assertNotNull("a handoff that reported success must have started the installer", started);
        assertEquals(Intent.ACTION_VIEW, started.getAction());
        assertEquals(OrbitLocalInstaller.APK_MIME_TYPE, started.getType());
        Uri uri = started.getData();
        assertNotNull(uri);
        assertEquals("the APK is shared as content, never as a file path",
                ContentResolver.SCHEME_CONTENT, uri.getScheme());
        assertEquals(OrbitLocalInstaller.fileProviderAuthority(activity), uri.getAuthority());
        assertTrue("the installer must be granted read access to the shared APK",
                (started.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
    }

    // ---- what must still be refused --------------------------------------------------------------------

    /**
     * Unchanged from Beta 1: only a file inside Orbit's own component cache may be installed. The
     * FileProvider fix widened what can be shared by exactly one directory, and nothing else.
     */
    @Test public void anApkOutsideTheComponentDirectoryIsRefused() throws Exception {
        File stray = new File(context.getCacheDir(), "not-orbit-local.apk");
        try (FileOutputStream out = new FileOutputStream(stray)) {
            out.write(new byte[]{1, 2, 3, 4});
        }
        expectRefusal(stray, "an APK outside Orbit's component directory");
        assertNull(shadowOf(activity).getNextStartedActivity());
    }

    /** Including one reached by climbing out of the directory with a relative path. */
    @Test public void aTraversalOutOfTheComponentDirectoryIsRefused() throws Exception {
        File escape = new File(OrbitLocalInstaller.componentDirectory(context),
                ".." + File.separator + "escaped.apk");
        try (FileOutputStream out = new FileOutputStream(escape.getCanonicalFile())) {
            out.write(new byte[]{1, 2, 3, 4});
        }
        expectRefusal(escape, "a path that climbs out of the component directory");
        assertNull(shadowOf(activity).getNextStartedActivity());
    }

    @Test public void aMissingApkIsRefusedRatherThanLaunched() {
        File missing = new File(OrbitLocalInstaller.componentDirectory(context), "absent.apk");
        expectRefusal(missing, "a component file that is not there");
        assertNull(shadowOf(activity).getNextStartedActivity());
    }

    @Test public void aNullApkIsRefused() {
        expectRefusal(null, "no file at all");
    }

    // ---- diagnostics -------------------------------------------------------------------------------------

    /**
     * A Beta failure must name its stage. One message covering every step is what made the device
     * report point at the wrong thing entirely.
     */
    @Test public void everyStageHasItsOwnConciseMessage() {
        java.util.Set<String> messages = new java.util.HashSet<>();
        for (OrbitLocalInstaller.InstallStage stage : OrbitLocalInstaller.InstallStage.values()) {
            assertFalse(stage + " needs a message", stage.message.trim().isEmpty());
            assertTrue(stage + " must stay one short sentence", stage.message.length() < 90);
            assertTrue("distinct stages must not share wording", messages.add(stage.message));
        }
        assertEquals("the stages are: missing APK, outside the directory, FileProvider, no "
                + "installer, and launch", 5, OrbitLocalInstaller.InstallStage.values().length);
    }

    /** No filesystem detail ever reaches the user-facing text. */
    @Test public void noStageMessageLeaksAPath() {
        for (OrbitLocalInstaller.InstallStage stage : OrbitLocalInstaller.InstallStage.values()) {
            String message = stage.message;
            assertFalse(message, message.contains("/"));
            assertFalse(message, message.contains("\\"));
            assertFalse(message, message.contains("cache"));
            assertFalse(message, message.toLowerCase(java.util.Locale.US).contains("data/"));
        }
    }

    /** A failed handoff is recorded where a Beta tester can read it back. */
    @Test public void aFailedHandoffIsRecordedForDiagnostics() throws Exception {
        DiagnosticStore.recordError(context, "");
        File stray = new File(context.getCacheDir(), "elsewhere.apk");
        try (FileOutputStream out = new FileOutputStream(stray)) {
            out.write(new byte[]{1});
        }
        expectRefusal(stray, "an APK outside the component directory");

        String recorded = DiagnosticStore.prefs(context).getString("last_error", "");
        assertTrue("the stage must be recorded for Beta diagnosis, was: " + recorded,
                recorded.contains("OUTSIDE_COMPONENT_DIRECTORY"));
        assertTrue(recorded.contains("Orbit Local component installer"));
    }

    // ---- the main updater is untouched ---------------------------------------------------------------------

    /**
     * Beta 2 changes only the component path. Orbit's own update installer keeps the mechanism it
     * has used for many releases, and the two remain deliberately identical.
     *
     * <p>Since the Google Play edition, the intent itself is built in the GitHub edition's
     * OrbitEdition (src/github), which both installers call, so the mechanism is read from there.
     */
    @Test public void theMainUpdaterInstallerIsUnchanged() {
        java.nio.file.Path updater = java.nio.file.Paths.get("").toAbsolutePath();
        for (java.nio.file.Path directory = updater; directory != null;
             directory = directory.getParent()) {
            java.nio.file.Path candidate = directory.resolve(
                    "app/src/main/java/com/orbit/assistant/OrbitUpdater.java");
            if (!java.nio.file.Files.isRegularFile(candidate)) continue;
            try {
                String source = new String(java.nio.file.Files.readAllBytes(candidate),
                        java.nio.charset.StandardCharsets.UTF_8);
                String edition = new String(java.nio.file.Files.readAllBytes(directory.resolve(
                        "app/src/github/java/com/orbit/assistant/OrbitEdition.java")),
                        java.nio.charset.StandardCharsets.UTF_8);
                assertTrue(source.contains("OrbitEdition.apkInstallerIntent(uri)"));
                assertTrue(edition.contains("Intent.ACTION_VIEW"));
                assertTrue(edition.contains("application/vnd.android.package-archive"));
                assertTrue(edition.contains("Intent.FLAG_GRANT_READ_URI_PERMISSION"));
                assertTrue(source.contains("FileProvider.getUriForFile"));
                assertTrue("the updater still writes into the cache directory it declares",
                        source.contains("new File(context.getCacheDir(), \"updates\")"));
                return;
            } catch (java.io.IOException e) {
                throw new AssertionError("could not read OrbitUpdater.java", e);
            }
        }
        fail("OrbitUpdater.java was not found");
    }

    // ---- helpers ---------------------------------------------------------------------------------------------

    private void expectRefusal(File apk, String why) {
        try {
            OrbitLocalInstaller.launchInstaller(activity, apk);
            fail("Orbit must refuse to install " + why);
        } catch (Exception expected) {
            assertNotNull("a refusal must explain itself", expected.getMessage());
        }
    }

    private static void assertNull(Object value) {
        if (value != null) fail("nothing should have been launched, but was: " + value);
    }
}
