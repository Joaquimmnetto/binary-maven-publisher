package com.github.joaquimmnetto.binarypublisher.consumer

import com.github.joaquimmnetto.binarypublisher.domain.VariantBinary
import org.junit.AssumptionViolatedException

/**
 * Builds a {@link VariantBinary} using the same {@code os}/{@code arch} shorthand as {@code packages.yaml}
 * for the JVM/OS this test suite is running on.
 */
final class CurrentPlatformYamlVariant {

    private CurrentPlatformYamlVariant() {
    }

    static VariantBinary create() {
        String osName = System.getProperty('os.name').toLowerCase(Locale.US)
        String osArch = System.getProperty('os.arch').toLowerCase(Locale.US)

        String yamlOs
        if (osName.contains('mac') || osName.contains('osx')) {
            yamlOs = 'macos'
        } else if (osName.contains('linux')) {
            yamlOs = 'linux'
        } else if (osName.contains('windows')) {
            yamlOs = 'windows'
        } else {
            throw new AssumptionViolatedException("unsupported consumer-test platform os.name=${osName}")
        }

        String yamlArch
        if (osArch == 'aarch64') {
            yamlArch = 'arm64'
        } else if (osArch in ['amd64', 'x86_64']) {
            yamlArch = 'x64'
        } else {
            throw new AssumptionViolatedException("unsupported consumer-test platform os.arch=${osArch}")
        }

        VariantBinary.fromUrl(yamlOs, yamlArch, null, 'https://example.invalid/unused.bin')
    }
}
