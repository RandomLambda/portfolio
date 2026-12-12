package name.abuchen.portfolio.ui.wizards.security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import name.abuchen.portfolio.junit.TaxonomyBuilder;
import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.money.CurrencyUnit;
import name.abuchen.portfolio.ui.wizards.security.EditSecurityModel.ClassificationLink;
import name.abuchen.portfolio.ui.wizards.security.EditSecurityModel.TaxonomyDesignation;

/**
 * What saving the security dialog does to the assignments.
 */
@SuppressWarnings("nls")
public class TaxonomyDesignationWeightTest
{
    private Security security;
    private Taxonomy taxonomy;
    private Assignment assignment;

    @Before
    public void setUp()
    {
        var client = new Client();
        security = new Security("S", CurrencyUnit.EUR);
        client.addSecurity(security);

        taxonomy = new TaxonomyBuilder() //
                        .addClassification("one") //
                        .addClassification("two") //
                        .addTo(client);

        assignment = new Assignment(security, 2500);
        assignment.setRank(3);
        assignment.setData("key", "value");
        classification("one").addAssignment(assignment);
    }

    private Classification classification(String id)
    {
        return taxonomy.getClassificationById(id);
    }

    private TaxonomyDesignation designation()
    {
        return new TaxonomyDesignation(taxonomy, security);
    }

    @Test
    public void testThatSavingWithoutChangesKeepsTheAssignment()
    {
        designation().applyChanges();

        assertEquals(1, classification("one").getAssignments().size());
        assertSame(assignment, classification("one").getAssignments().get(0));
        assertEquals(2500, assignment.getWeight());
        assertEquals(3, assignment.getRank());
        assertEquals("value", assignment.getData("key"));
    }

    @Test
    public void testThatChangingTheWeightKeepsRankAndData()
    {
        var designation = designation();
        designation.getLinks().get(0).setWeight(4000);
        designation.applyChanges();

        assertSame(assignment, classification("one").getAssignments().get(0));
        assertEquals(4000, assignment.getWeight());
        assertEquals(3, assignment.getRank());
        assertEquals("value", assignment.getData("key"));
    }

    @Test
    public void testThatChangingTheClassificationCreatesANewAssignment()
    {
        var designation = designation();
        designation.getLinks().get(0).setClassification(classification("two"));
        designation.applyChanges();

        assertTrue(classification("one").getAssignments().isEmpty());

        var created = classification("two").getAssignments().get(0);
        assertEquals(2500, created.getWeight());
        assertEquals(Integer.MAX_VALUE, created.getRank());
        assertNull(created.getData("key"));
    }

    @Test
    public void testThatRemovingTheLinkRemovesTheAssignment()
    {
        var designation = designation();
        designation.getLinks().clear();
        designation.applyChanges();

        assertTrue(classification("one").getAssignments().isEmpty());
    }

    @Test
    public void testThatAddedLinksBecomeAssignments()
    {
        var designation = designation();
        var link = new ClassificationLink();
        link.setClassification(classification("two"));
        designation.getLinks().add(link);
        designation.applyChanges();

        assertEquals(1, classification("one").getAssignments().size());
        assertEquals(Classification.ONE_HUNDRED_PERCENT, classification("two").getAssignments().get(0).getWeight());
    }

    @Test
    public void testThatInvalidWeightsAreRejected()
    {
        var designation = designation();
        assertTrue(designation.validateAssignments().isOK());

        var link = new ClassificationLink();
        link.setClassification(classification("two"));
        designation.getLinks().add(link);
        // 25 % + 100 %
        assertFalse(designation.validateAssignments().isOK());

        link.setWeight(7500);
        assertTrue(designation.validateAssignments().isOK());

        link.setWeight(0);
        assertFalse(designation.validateAssignments().isOK());

        link.setWeight(100);
        link.setClassification(classification("one"));
        assertFalse(designation.validateAssignments().isOK());
    }
}
