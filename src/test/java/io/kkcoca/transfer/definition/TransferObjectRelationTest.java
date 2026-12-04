package io.kkcoca.transfer.definition;

import org.junit.jupiter.api.Test;

import java.util.List;

import static io.kkcoca.transfer.definition.TransferObjectRelation.relation;
import static org.junit.jupiter.api.Assertions.*;

/** {@link TransferObjectRelation} 链式关系定义测试。 */
class TransferObjectRelationTest {

    private static final TransferObjectDefinition<RootObject> ROOT =
            TransferObjectDefinition.from(RootObject.class);
    private static final TransferObjectDefinition<ChildObject> CHILD =
            TransferObjectDefinition.from(ChildObject.class);
    private static final TransferObjectDefinition<GrandchildObject> GRANDCHILD =
            TransferObjectDefinition.from(GrandchildObject.class);
    private static final TransferObjectDefinition<SiblingObject> SIBLING =
            TransferObjectDefinition.from(SiblingObject.class);

    @Test
    void endShouldReturnParentAndAllowAnotherChildDefinition() {
        TransferObjectRelation<RootObject, Void> root = relation(ROOT)
                .children(CHILD, RootObject::getId, "ROOT_ID")
                    .children(GRANDCHILD, ChildObject::getId, "CHILD_ID")
                    .end()
                .end()
                .children(SIBLING, RootObject::getId, "ROOT_ID")
                .end();

        assertEquals(2, root.childRelations().size());
        assertEquals(1, root.childRelations().get(0).relation().childRelations().size());
        assertEquals("SiblingObject",
                root.childRelations().get(1).relation().definition().getObjectType());
    }

    @Test
    void recursiveShouldKeepCurrentCursorAndReferenceAncestor() {
        TransferObjectRelation<RootObject, Void> root = relation(ROOT);
        TransferObjectRelation<ChildObject, TransferObjectRelation<RootObject, Void>> child =
                root.children(CHILD, RootObject::getId, "ROOT_ID");

        TransferObjectRelation<ChildObject, TransferObjectRelation<RootObject, Void>> current =
                child.recursive(ROOT, ChildObject::getRootId, "ID");

        assertEquals(child, current);
        assertEquals(root, current.end());
        assertEquals(1, child.recursiveRelations().size());
    }

    @Test
    void shouldRejectOrdinaryChildThatPointsToAncestor() {
        TransferObjectRelation<ChildObject, TransferObjectRelation<RootObject, Void>> child = relation(ROOT)
                .children(CHILD, RootObject::getId, "ROOT_ID");

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> child.children(ROOT, ChildObject::getRootId, "ID"));

        assertTrue(exception.getMessage().contains("recursive"));
    }

    @Test
    void shouldRejectOrdinaryChildThatPointsToCurrentObject() {
        TransferObjectRelation<RootObject, Void> root = relation(ROOT);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> root.children(ROOT, RootObject::getId, "ID"));

        assertTrue(exception.getMessage().contains("recursive"));
    }

    @Test
    void shouldRejectRecursiveTargetOutsideCurrentParentPath() {
        TransferObjectRelation<ChildObject, TransferObjectRelation<RootObject, Void>> child = relation(ROOT)
                .children(CHILD, RootObject::getId, "ROOT_ID");

        assertThrows(IllegalArgumentException.class,
                () -> child.recursive(SIBLING, ChildObject::getRootId, "ID"));
    }

    @Test
    void shouldRejectEndOnRootAndExposeReadOnlyRelationCollections() {
        TransferObjectRelation<RootObject, Void> root = relation(ROOT)
                .children(CHILD, RootObject::getId, "ROOT_ID")
                .end();

        assertThrows(IllegalStateException.class, root::end);
        List<TransferObjectRelation.ChildRelation> children = root.childRelations();
        assertThrows(UnsupportedOperationException.class, children::clear);
    }

    @Test
    void shouldRejectMissingDefinitionResolverAndFilterColumn() {
        TransferObjectRelation<RootObject, Void> root = relation(ROOT);

        assertThrows(IllegalArgumentException.class,
                () -> root.children(null, RootObject::getId, "ID"));
        assertThrows(IllegalArgumentException.class,
                () -> root.children(CHILD, null, "ROOT_ID"));
        assertThrows(IllegalArgumentException.class,
                () -> root.children(CHILD, RootObject::getId, " "));
        assertThrows(IllegalArgumentException.class,
                () -> root.children(CHILD, RootObject::getId, "ID or 1=1"));
    }

    @Test
    void skipCleanShouldOnlyApplyToCurrentRelationNode() {
        TransferObjectRelation<RootObject, Void> root = relation(ROOT);
        TransferObjectRelation<ChildObject, TransferObjectRelation<RootObject, Void>> child =
                root.children(CHILD, RootObject::getId, "ROOT_ID")
                .skipClean();
        TransferObjectRelation<GrandchildObject,
                TransferObjectRelation<ChildObject, TransferObjectRelation<RootObject, Void>>> grandchild = child.children(
                GRANDCHILD, ChildObject::getId, "CHILD_ID");

        assertFalse(root.cleanSkipped());
        assertTrue(child.cleanSkipped());
        assertFalse(grandchild.cleanSkipped());
    }

    @TransferObject(objectType = "RootObject", tableName = "T_ROOT_OBJECT")
    static class RootObject extends TransferRecord {
    }

    @TransferObject(objectType = "ChildObject", tableName = "T_CHILD_OBJECT")
    static class ChildObject extends TransferRecord {
        Long getRootId() { return getLong("ROOT_ID"); }
    }

    @TransferObject(objectType = "GrandchildObject", tableName = "T_GRANDCHILD_OBJECT")
    static class GrandchildObject extends TransferRecord {
    }

    @TransferObject(objectType = "SiblingObject", tableName = "T_SIBLING_OBJECT")
    static class SiblingObject extends TransferRecord {
    }
}
