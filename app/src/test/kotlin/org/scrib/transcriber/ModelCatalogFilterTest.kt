package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelCatalogFilterTest {
    private val rows = listOf(
        model("active", RowState.Active, recommended = true),
        model("imported", RowState.Installed, custom = true),
        model("recommended", RowState.NotDownloaded, recommended = true),
        model("pending", RowState.Downloading),
        model("failed", RowState.Failed, recommended = true),
        model("available", RowState.NotDownloaded)
    )

    @Test fun allKeepsEveryModelInCatalogOrder() {
        assertEquals(rows, rows.filter(ModelCatalogFilter.All::matches))
    }

    @Test fun installedIncludesActiveAndImportedButNotIncompleteDownloads() {
        assertEquals(
            listOf("active", "imported"),
            rows.filter(ModelCatalogFilter.Installed::matches).map { it.id }
        )
    }

    @Test fun recommendedWorksIndependentlyOfInstallState() {
        assertEquals(
            listOf("active", "recommended", "failed"),
            rows.filter(ModelCatalogFilter.Recommended::matches).map { it.id }
        )
    }

    private fun model(
        id: String,
        state: RowState,
        recommended: Boolean = false,
        custom: Boolean = false
    ) = ModelRow(
        id, id, "", false, 0, 1, recommended, custom, state, 0
    )
}
