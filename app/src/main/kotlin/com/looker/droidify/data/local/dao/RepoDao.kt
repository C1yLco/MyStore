package com.looker.droidify.data.local.dao

import androidx.room.Dao
import androidx.room.MapColumn
import androidx.room.Query
import com.looker.droidify.data.local.model.CategoryEntity
import com.looker.droidify.data.local.model.LocalizedRepoIconEntity
import com.looker.droidify.data.local.model.MirrorEntity
import com.looker.droidify.data.local.model.RepoEntity
import com.looker.droidify.data.model.CatalogCategory
import kotlinx.coroutines.flow.Flow

// Keep in sync with CatalogueLanguage.rank. Compare locale tags, never translated text.
private const val LOCALE_ORDER = """
    ORDER BY CASE lower(replace(locale, '_', '-'))
        WHEN 'zh-cn' THEN 0 WHEN 'zh-rcn' THEN 0
        WHEN 'zh-hans-cn' THEN 1 WHEN 'zh-hans' THEN 2
        WHEN 'zh-sg' THEN 3 WHEN 'zh-hans-sg' THEN 3 WHEN 'zh' THEN 4
        WHEN 'zh-tw' THEN 5 WHEN 'zh-hk' THEN 5 WHEN 'zh-mo' THEN 5
        WHEN 'zh-hant' THEN 5 WHEN 'zh-hant-tw' THEN 5
        WHEN 'zh-hant-hk' THEN 5 WHEN 'zh-hant-mo' THEN 5
        WHEN 'en-us' THEN 6 WHEN 'en' THEN 7 ELSE 8 END, locale LIMIT 1
"""

@Dao
interface RepoDao {

    @Query("SELECT * FROM repository")
    fun stream(): Flow<List<RepoEntity>>

    @Query("SELECT id FROM repository")
    suspend fun ids(): List<Int>

    @Query("SELECT EXISTS (SELECT 1 FROM repository)")
    suspend fun hasAny(): Boolean

    @Query("SELECT * FROM repository WHERE id = :repoId")
    fun repo(repoId: Int): Flow<RepoEntity?>

    @Query("SELECT * FROM repository WHERE id = :repoId")
    suspend fun getRepo(repoId: Int): RepoEntity?

    @Query("SELECT id, address FROM repository WHERE id IN (:ids)")
    suspend fun getAddressByIds(ids: List<Int>): Map<
        @MapColumn("id")
        Int,
        @MapColumn("address")
        String,
        >

    /**
     * Prefer mainland Chinese, then other simplified tags, then Chinese fallback.
     * [CatalogCategory.defaultName] stays the English key used for filtering and the icon mapping.
     *
     * Only categories some app is actually in. A category is never deleted from this table (nothing
     * ties it to the repository that declared it), so one a repository has stopped declaring, or that
     * left with the repository itself, would otherwise sit in the list for ever and open on nothing.
     *
     * Every category a repository whose address is not one of [shippedAddresses] declares (Omnify's
     * own, trailing slash trimmed, which is how the repositories list tells the two apart as well) comes
     * first: the user's own repository brings one category among a hundred, and it is the one they went
     * looking for. [CatalogCategory.ownRepo], which gives it an icon of its own, is only true when none
     * of the shipped repositories declares it as well: the user's app filed under F-Droid's "Multimedia"
     * keeps that category's own icon.
     */
    @Query(
        """
        SELECT category.defaultName AS defaultName,
            COALESCE((
                SELECT name FROM category AS translation
                WHERE translation.defaultName = category.defaultName AND trim(name) != ''
                $LOCALE_ORDER
            ), category.defaultName) AS name,
            EXISTS (
                SELECT 1 FROM category_repo_relation
                JOIN repository ON repository.id = category_repo_relation.id
                WHERE category_repo_relation.defaultName = category.defaultName
                    AND RTRIM(repository.address, '/') NOT IN (:shippedAddresses)
            ) AND NOT EXISTS (
                SELECT 1 FROM category_repo_relation
                JOIN repository ON repository.id = category_repo_relation.id
                WHERE category_repo_relation.defaultName = category.defaultName
                    AND RTRIM(repository.address, '/') IN (:shippedAddresses)
            ) AS ownRepo
        FROM category
        WHERE EXISTS (
            SELECT 1 FROM category_app_relation
            WHERE category_app_relation.defaultName = category.defaultName
        )
        GROUP BY category.defaultName
        ORDER BY EXISTS (
                SELECT 1 FROM category_repo_relation
                JOIN repository ON repository.id = category_repo_relation.id
                WHERE category_repo_relation.defaultName = category.defaultName
                    AND RTRIM(repository.address, '/') NOT IN (:shippedAddresses)
            ) DESC,
            name COLLATE NOCASE
        """,
    )
    fun categoriesLocalized(shippedAddresses: List<String>): Flow<List<CatalogCategory>>

    @Query(
        """
        SELECT category.* FROM category
        JOIN category_repo_relation ON category.defaultName = category_repo_relation.defaultName
        WHERE category_repo_relation.id = :repoId
        """,
    )
    fun categoriesByRepoId(repoId: Int): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM mirror WHERE repoId = :repoId")
    suspend fun mirrors(repoId: Int): List<MirrorEntity>

    @Query("SELECT * FROM mirror")
    fun mirrors(): Flow<List<MirrorEntity>>

    @Query("UPDATE repository SET timestamp = NULL WHERE id = :id")
    suspend fun resetTimestamp(id: Int)

    @Query("DELETE FROM repository WHERE id = :id")
    suspend fun delete(id: Int)

    @Query("SELECT name FROM localized_repo_name WHERE repoId = :id AND trim(name) != '' $LOCALE_ORDER")
    suspend fun name(id: Int): String?

    @Query("SELECT description FROM localized_repo_description WHERE repoId = :id AND trim(description) != '' $LOCALE_ORDER")
    suspend fun description(id: Int): String?

    @Query("SELECT * FROM localized_repo_icon WHERE repoId = :id $LOCALE_ORDER")
    suspend fun icon(id: Int): LocalizedRepoIconEntity?

    /** Every icon row a repo holds, whatever its locale, so a logo that isn't the one expected can be
     *  compared against what a sync actually stored. Debug trail only (see trailRepoIcon). */
    @Query("SELECT * FROM localized_repo_icon WHERE repoId = :id")
    suspend fun allIcons(id: Int): List<LocalizedRepoIconEntity>
}
