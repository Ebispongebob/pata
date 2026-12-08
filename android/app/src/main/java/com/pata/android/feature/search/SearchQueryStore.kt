package com.pata.android.feature.search

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface SearchQueryStore {
    suspend fun readLastQuery(): String?
    suspend fun writeLastQuery(query: String)
}

class SharedPreferencesSearchQueryStore(context: Context) : SearchQueryStore {
    private val appContext = context.applicationContext

    override suspend fun readLastQuery(): String? = withContext(Dispatchers.IO) {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_QUERY, null)
    }

    override suspend fun writeLastQuery(query: String) = withContext(Dispatchers.IO) {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_QUERY, query)
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "pata_feature_search"
        const val KEY_LAST_QUERY = "last_query"
    }
}
