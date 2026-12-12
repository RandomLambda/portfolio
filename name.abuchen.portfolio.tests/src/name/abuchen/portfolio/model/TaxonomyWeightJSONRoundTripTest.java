package name.abuchen.portfolio.model;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.Test;

import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.money.CurrencyUnit;

/**
 * Export and import of weights as JSON.
 */
@SuppressWarnings("nls")
public class TaxonomyWeightJSONRoundTripTest
{
    private final Client client = new Client();
    private final Taxonomy taxonomy = new Taxonomy("T");
    private final Classification root = new Classification("root", "Root");
    private final Classification one = new Classification(root, "one", "One");
    private final Classification two = new Classification(root, "two", "Two");

    public TaxonomyWeightJSONRoundTripTest()
    {
        taxonomy.setRootNode(root);
        root.addChild(one);
        root.addChild(two);
        client.addTaxonomy(taxonomy);
    }

    private Security security(String name)
    {
        var security = new Security(name, CurrencyUnit.EUR);
        client.addSecurity(security);
        return security;
    }

    private String export(Taxonomy source) throws IOException
    {
        var out = new ByteArrayOutputStream();
        new TaxonomyJSONExporter(source).export(out);
        return out.toString(StandardCharsets.UTF_8);
    }

    private void importInto(Taxonomy target, String json) throws IOException
    {
        new TaxonomyJSONImporter(client, target).importTaxonomy(new StringReader(json));
    }

    private static Map<String, Integer> weights(Taxonomy source)
    {
        var answer = new LinkedHashMap<String, Integer>();
        source.foreach(new Taxonomy.Visitor()
        {
            @Override
            public void visit(Classification classification, Assignment assignment)
            {
                answer.put(classification.getName() + "/" + assignment.getInvestmentVehicle().getName(),
                                assignment.getWeight());
            }
        });
        return answer;
    }

    @Test
    public void testThatEveryWeightSurvivesExportAndImport() throws IOException
    {
        var batch = 500;

        for (int start = 1; start <= Classification.ONE_HUNDRED_PERCENT; start += batch)
        {
            var other = new Client();
            var source = new Taxonomy("T");
            var sourceRoot = new Classification("root", "Root");
            var classification = new Classification(sourceRoot, "one", "One");
            source.setRootNode(sourceRoot);
            sourceRoot.addChild(classification);
            other.addTaxonomy(source);

            for (int weight = start; weight < start + batch; weight++)
            {
                var security = new Security("S" + weight, CurrencyUnit.EUR);
                other.addSecurity(security);
                classification.addAssignment(new Assignment(security, weight));
            }

            var target = source.copy();
            target.getRoot().getChildren().get(0).clearAssignments();

            new TaxonomyJSONImporter(other, target).importTaxonomy(new StringReader(export(source)));

            assertThat(weights(target), is(weights(source)));
        }
    }

    @Test
    public void testThatUpdatingAWeightKeepsRankAndData() throws IOException
    {
        var security = security("S");
        var assignment = new Assignment(security, 2000);
        assignment.setRank(5);
        assignment.setData("key", "value");
        one.addAssignment(assignment);

        var json = export(taxonomy).replace("20.0", "30.0");
        importInto(taxonomy, json);

        assertThat(one.getAssignments().size(), is(1));
        assertThat(one.getAssignments().get(0), is(assignment));
        assertThat(assignment.getWeight(), is(3000));
        assertThat(assignment.getRank(), is(5));
        assertThat(assignment.getData("key"), is("value"));
    }

    @Test
    public void testThatAssignmentsMissingInTheFileAreDeleted() throws IOException
    {
        var security = security("S");
        one.addAssignment(new Assignment(security, 2000));
        var json = export(taxonomy);

        two.addAssignment(new Assignment(security, 3000));
        importInto(taxonomy, json);

        assertThat(weights(taxonomy), is(Map.of("One/S", 2000)));
    }

    @Test
    public void testThatWeightsAboveOneHundredPercentAreRejected() throws IOException
    {
        var security = security("S");
        one.addAssignment(new Assignment(security, 6000));
        two.addAssignment(new Assignment(security, 4000));

        var json = export(taxonomy).replace("40.0", "50.0");
        two.clearAssignments();
        importInto(taxonomy, json);

        assertThat(weights(taxonomy), is(Map.of("One/S", 6000)));
    }
}
