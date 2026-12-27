package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/** The locale that the services of Intl choose from those that a script asks for. */
public class LocaleResolutionTest extends BaseJavetTest {
    @Test
    public void testDefaultLocale() {
        String script = """
                ['Collator', 'DateTimeFormat', 'DisplayNames', 'DurationFormat', 'ListFormat', 'NumberFormat', 'PluralRules', 'RelativeTimeFormat', 'Segmenter']
                  .flatMap((name) => ['xx', 'und-Latn', ['tlh-US', 'zxx'], []].map((locales) => new Intl[name](locales, { type: name === 'DisplayNames' ? 'region' : undefined }).resolvedOptions().locale))
                  .join();""";
        Locale locale = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("da-DK"));
            assertThat(resetContext().eval(script).toString().split(",")).hasSize(36).containsOnly("da-DK");
            assertThat(resetContext().eval("new Intl.DisplayNames('xx', { type: 'region' }).of('DE')").toString())
                    .isEqualTo("Tyskland");
            // The case of letters depends on the first locale, even if there is no data for it.
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertThat(resetContext()
                    .eval("'i'.toLocaleUpperCase('xx') + 'i'.toLocaleUpperCase(['xx', 'tr']) + 'i'.toLocaleUpperCase()")
                    .toString()).isEqualTo("II\u0130");
        } finally {
            Locale.setDefault(locale);
        }
    }

    @Test
    public void testExtensions() {
        assertStringWithJavet(
                """
                        // Only the preferences that a service has are left.
                        ['Collator', 'DateTimeFormat', 'DisplayNames', 'DurationFormat', 'ListFormat', 'NumberFormat', 'PluralRules', 'RelativeTimeFormat', 'Segmenter']
                          .flatMap((name) => ['en-u-nu-thai', 'en-u-foo-nu-thai', 'en-a-foo-x-bar', 'en-0-abc-u-nu-thai', 'en-a-bcd-u-nu-thai-x-foo', 'en-t-de-u-nu-thai', 'de-u-co-phonebk', 'ar-u-ca-islamicc', 'en-u-kn-hc-h23', 'iw', 'mo']
                            .map((tag) => `${name} ${tag} ${new Intl[name](tag, { type: name === 'DisplayNames' ? 'region' : undefined }).resolvedOptions().locale} ${Intl[name].supportedLocalesOf(tag)}`))
                          .join('\\n');""");
    }

    @Test
    public void testFirstSupportedLocale() {
        assertStringWithJavet(
                """
                        ['Collator', 'DateTimeFormat', 'DisplayNames', 'DurationFormat', 'ListFormat', 'NumberFormat', 'PluralRules', 'RelativeTimeFormat', 'Segmenter']
                          .flatMap((name) => [['xx', 'de'], ['tlh-US', 'fr', 'de'], ['xx-u-nu-thai', 'ar-u-nu-latn'], ['zxx', 'und', 'mo']]
                            .map((tags) => `${name} ${new Intl[name](tags, { type: name === 'DisplayNames' ? 'region' : undefined }).resolvedOptions().locale} ${Intl[name].supportedLocalesOf(tags)}`))
                          .join('\\n');""",
                "new Intl.NumberFormat(['xx', 'de']).format(1234.5)");
    }

    @Test
    public void testLanguagesOfCldr() {
        // Which languages there are does not depend on those of Java.
        assertThat(resetContext()
                .eval("""
                        Intl.NumberFormat.supportedLocalesOf(['ars', 'vec', 'szl', 'kxv', 'shn', 'blo', 'tw', 'tlh', 'xx']).join()""")
                .toString()).isEqualTo("ars,vec,szl,kxv,shn,blo,ak");
    }
}
