package com.brainiac.booklark.sources

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.brainiac.booklark.core.sources.ArchiveLoans
import com.brainiac.booklark.core.sources.CatalogEntry
import com.brainiac.booklark.core.sources.CatalogException
import com.brainiac.booklark.data.AppDatabase
import com.brainiac.booklark.data.LoanEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Books kept in Borrowed: the loans table, its place in the database, and looking a book up on the Archive. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LoansTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var server: MockWebServer
    private val items = HashMap<String, String>()
    private lateinit var db: AppDatabase

    @Before fun up() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val id = request.url.encodedPath.removePrefix("/metadata/")
                return items[id]?.let { MockResponse.Builder().addHeader("Content-Type", "application/json").body(it).build() }
                    ?: MockResponse.Builder().code(404).body("{}").build()
            }
        }
        server.start()
        db = AppDatabase.inMemory(context)
    }

    @After fun down() {
        db.close()
        server.close()
    }

    /** The Archive's addresses answered by the local server. */
    private fun client() = CatalogClient(
        OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request()
            chain.proceed(r.newBuilder().url(server.url(r.url.encodedPath)).build())
        }.build(),
        "Booklark/test", gap = 0, secure = false,
    )

    private fun book(id: String, title: String) = CatalogEntry(id, title, listOf("Jane Austen", "R. W. Chapman"))

    @Test fun loansAreKeptEndingSoonestFirst() = runBlocking {
        var now = 1_000_000L
        val loans = Loans(db.loans(), client(), clock = { now })
        loans.add(book("pride", "Pride and Prejudice"), ArchiveLoans.FORTNIGHT)
        val hour = loans.add(book("emma", "Emma"), ArchiveLoans.HOUR)
        assertEquals(LoanEntity("emma", "Emma", "Jane Austen, R. W. Chapman", 1_000_000L, 1_000_000L + ArchiveLoans.HOUR), hour)
        assertEquals(listOf("emma", "pride"), loans.all.first().map { it.item })

        // borrowed again for a fortnight: the new loan replaces the old
        now += 30 * 60_000L
        loans.add(book("emma", "Emma"), ArchiveLoans.FORTNIGHT)
        assertEquals(listOf("pride", "emma"), loans.all.first().map { it.item })
        assertEquals(now + ArchiveLoans.FORTNIGHT, loans.get("emma")!!.until)

        loans.remove("pride")
        assertEquals(listOf("emma"), loans.all.first().map { it.item })
        assertNull(loans.get("pride"))
    }

    @Test fun onlyBooksTheArchiveLendsAreLookedUp() = runBlocking {
        items["emma00aust"] = """{"metadata":{"identifier":"emma00aust","mediatype":"texts","title":"Emma","creator":"Austen, Jane"},"files":[]}"""
        items["americana"] = """{"metadata":{"identifier":"americana","mediatype":"collection","title":"American Libraries"},"files":[]}"""
        val loans = Loans(db.loans(), client())
        val emma = loans.item("emma00aust")
        assertEquals("emma00aust", emma.id)
        assertEquals("Emma", emma.title)
        assertEquals(listOf("Jane Austen"), emma.authors)
        val refused = runCatching { loans.item("americana") }.exceptionOrNull()
        assertTrue(refused is CatalogException)
        assertTrue(refused!!.message!!.contains("isn't a book the Archive lends"))
    }

    @Test fun aVersion5LibraryGainsLoansAndKeepsItsBooks() {
        // a library as version 5 made it, from the schema Room wrote out then
        val schema = JSONObject(File("schemas/com.brainiac.booklark.data.AppDatabase/5.json").readText()).getJSONObject("database")
        assertEquals(5, schema.getInt("version"))
        val name = "loans-migration.db"
        context.deleteDatabase(name)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(object : SupportSQLiteOpenHelper.Callback(5) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    val entities = schema.getJSONArray("entities")
                    for (i in 0 until entities.length()) {
                        val e = entities.getJSONObject(i)
                        val table = e.getString("tableName")
                        db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
                        val indices = e.optJSONArray("indices") ?: continue
                        for (j in 0 until indices.length()) db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                    }
                    val setup = schema.getJSONArray("setupQueries")
                    for (j in 0 until setup.length()) db.execSQL(setup.getString(j))
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build(),
        )
        helper.writableDatabase.execSQL("INSERT INTO folders (id, parentId, name, created) VALUES (7, NULL, 'Austen', 123)")
        helper.close()

        val room = Room.databaseBuilder(context, AppDatabase::class.java, name).allowMainThreadQueries().build()
        try {
            runBlocking {
                assertEquals(listOf("Austen"), room.folders().all().first().map { it.name })
                val loan = LoanEntity("emma00aust", "Emma", "Jane Austen", 1L, 2L)
                room.loans().put(loan)
                assertEquals(loan, room.loans().get("emma00aust"))
            }
            assertEquals(6, room.openHelper.readableDatabase.version)
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }
}
