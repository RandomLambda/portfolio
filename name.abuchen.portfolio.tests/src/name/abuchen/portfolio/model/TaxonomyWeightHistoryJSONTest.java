package name.abuchen.portfolio.model;

import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.not;
import static org.hamcrest.MatcherAssert.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import org.junit.Test;

import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.money.CurrencyUnit;

@SuppressWarnings("nls")
public class TaxonomyWeightHistoryJSONTest
{
    private static final LocalDate D2020 = LocalDate.of(2020, 8, 1);
    private static final LocalDate D2024 = LocalDate.of(2024, 1, 1);

    private final Client client = new Client();
    private final Security security = new Security("ETF", CurrencyUnit.EUR);
    private final Taxonomy taxonomy = new Taxonomy("Regions");
    private final Classification root = new Classification("root", "Root");
    private final Classification europe = new Classification(root, "europe", "Europe");
    private final Classification america = new Classification(root, "america", "America");
    private final Classification asia = new Classification(root, "asia", "Asia");

    public TaxonomyWeightHistoryJSONTest()
    {
        taxonomy.setRootNode(root);
        root.addChild(europe);
        root.addChild(america);
        root.addChild(asia);
        client.addSecurity(security);
        client.addTaxonomy(taxonomy);
    }

    private void assign(Classification classification, int percent)
    {
        classification.addAssignment(new Assignment(security, percent * 100));
    }

    private static String dated(String category, double weight, String validFrom)
    {
        return "{\"path\":[\"" + category + "\"],\"weight\":" + weight
                        + (validFrom == null ? "" : ",\"validFrom\":\"" + validFrom + "\"") + "}";
    }

    private TaxonomyJSONImporter.ImportResult importCategories(String... categories) throws IOException
    {
        var json = "{\"instruments\":[{\"identifiers\":{\"name\":\"ETF\"},\"categories\":["
                        + String.join(",", categories) + "]}]}";
        return new TaxonomyJSONImporter(client, taxonomy).importTaxonomy(new StringReader(json));
    }

    private int weight(Classification classification, LocalDate date)
    {
        return classification.getAssignments().stream().mapToInt(a -> a.getWeight(date)).sum();
    }

    private String export() throws IOException
    {
        var out = new ByteArrayOutputStream();
        new TaxonomyJSONExporter(taxonomy).export(out);
        return out.toString(StandardCharsets.UTF_8);
    }

    private static boolean hasError(TaxonomyJSONImporter.ImportResult result)
    {
        return result.getChanges().stream().anyMatch(c -> c.getOperation() == TaxonomyJSONImporter.Operation.ERROR);
    }

    @Test
    public void datedWeightsAreAppended() throws IOException
    {
        assign(europe, 60);
        assign(america, 40);

        var result = importCategories(dated("Europe", 53, "2020-08-01"), dated("America", 40, "2020-08-01"),
                        dated("Asia", 7, "2020-08-01"));

        assertThat(hasError(result), is(false));
        assertThat(weight(europe, D2020.minusDays(1)), is(6000));
        assertThat(weight(europe, D2020), is(5300));
        assertThat(weight(america, D2020), is(4000));
        assertThat(weight(asia, D2020.minusDays(1)), is(0));
        assertThat(weight(asia, D2020), is(700));
        assertThat(america.getAssignments().get(0).hasHistory(), is(false));
    }

    @Test
    public void categoriesMissingFromADateAreNoLongerHeld() throws IOException
    {
        assign(europe, 60);
        assign(america, 40);

        importCategories(dated("Europe", 100, "2020-08-01"));

        assertThat(weight(america, D2020.minusDays(1)), is(4000));
        assertThat(weight(america, D2020), is(0));
    }

    @Test
    public void anEarlierDateDoesNotChangeLaterPeriods() throws IOException
    {
        assign(europe, 60);
        assign(america, 40);
        importCategories(dated("Europe", 30, "2024-01-01"), dated("America", 70, "2024-01-01"));

        importCategories(dated("Europe", 53, "2020-08-01"), dated("America", 40, "2020-08-01"),
                        dated("Asia", 7, "2020-08-01"));

        assertThat(weight(asia, D2020), is(700));
        assertThat(weight(asia, D2024), is(0));
        assertThat(weight(europe, D2024), is(3000));
        assertThat(weight(america, D2024), is(7000));
    }

    @Test
    public void severalDatesCanBeImportedAtOnce() throws IOException
    {
        importCategories(dated("Europe", 100, "2024-01-01"), dated("Europe", 60, "2020-08-01"),
                        dated("America", 40, "2020-08-01"));

        // nothing was assigned before, so the first weights apply to the past
        assertThat(weight(europe, D2020.minusDays(1)), is(6000));
        assertThat(weight(europe, D2024), is(10000));
        assertThat(weight(america, D2024), is(0));
    }

    @Test
    public void moreThanOneHundredPercentOnADateIsRejected() throws IOException
    {
        assign(europe, 60);

        var result = importCategories(dated("Europe", 60, "2020-08-01"), dated("Asia", 50, "2020-08-01"));

        assertThat(hasError(result), is(true));
        assertThat(europe.getAssignments().get(0).hasHistory(), is(false));
        assertThat(asia.getAssignments().isEmpty(), is(true));
    }

    @Test
    public void mixingDatedAndUndatedEntriesIsRejected() throws IOException
    {
        assign(europe, 60);

        var result = importCategories(dated("Europe", 50, "2020-08-01"), dated("Asia", 10, null));

        assertThat(hasError(result), is(true));
        assertThat(weight(europe, D2020), is(6000));
        assertThat(asia.getAssignments().isEmpty(), is(true));
    }

    @Test
    public void undatedImportKeepsTheHistoryAndChangesTodaysWeight() throws IOException
    {
        assign(europe, 60);
        importCategories(dated("Europe", 53, "2020-08-01"));

        importCategories(dated("Europe", 55, null));

        assertThat(weight(europe, D2020.minusDays(1)), is(6000));
        assertThat(weight(europe, D2020), is(5500));
    }

    @Test
    public void historySurvivesExportAndImport() throws IOException
    {
        assign(europe, 60);
        assign(america, 40);
        importCategories(dated("Europe", 53, "2020-08-01"), dated("America", 40, "2020-08-01"),
                        dated("Asia", 7, "2020-08-01"));
        var json = export();
        var expected = List.of(europe.getAssignments().get(0).getHistory(), asia.getAssignments().get(0).getHistory());

        europe.clearAssignments();
        america.clearAssignments();
        asia.clearAssignments();
        var result = new TaxonomyJSONImporter(client, taxonomy).importTaxonomy(new StringReader(json));

        assertThat(hasError(result), is(false));
        assertThat(List.of(europe.getAssignments().get(0).getHistory(), asia.getAssignments().get(0).getHistory()),
                        is(expected));
        assertThat(europe.getAssignments().get(0).getInitialWeight(), is(6000));
        assertThat(asia.getAssignments().get(0).getInitialWeight(), is(0));
    }

    @Test
    public void exportWithoutHistoryLooksAsBefore() throws IOException
    {
        assign(europe, 60);

        assertThat(export(), not(containsString("history")));
    }

    @Test(expected = IOException.class)
    public void anInvalidDateIsReported() throws IOException
    {
        importCategories(dated("Europe", 50, "01.08.2020"));
    }
}
