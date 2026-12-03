package com.fieldbook.tracker.activities

import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.util.Log
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.HorizontalScrollView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import com.fieldbook.tracker.R
import com.fieldbook.tracker.database.DataHelper
import com.fieldbook.tracker.database.dao.ObservationUnitPropertyDao
import com.fieldbook.tracker.fieldui.FieldGrid
import com.fieldbook.tracker.fieldui.FieldMapView
import com.fieldbook.tracker.fieldui.FieldProgress
import com.fieldbook.tracker.preferences.GeneralKeys
import com.fieldbook.tracker.utilities.InsetHandler
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Field map: the current field as a grid of rows and columns, each entry colored by how many of
 * the active traits it already has. Tapping an entry returns it to the collect screen, using the
 * same result contract as the data grid ("result" = unique id).
 */
@AndroidEntryPoint
class FieldMapActivity : ThemedActivity() {

    companion object {
        private const val TAG = "FieldMapActivity"
        const val EXTRA_CURRENT_ENTRY = "com.fieldbook.tracker.FIELD_MAP_CURRENT_ENTRY"

        private const val KEY_ROW = "com.fieldbook.tracker.FIELD_MAP_ROW"
        private const val KEY_COLUMN = "com.fieldbook.tracker.FIELD_MAP_COLUMN"
        private const val KEY_REVERSE = "com.fieldbook.tracker.FIELD_MAP_REVERSE"
        private const val ZOOM_STEP = 1.25f
    }

    @Inject
    lateinit var database: DataHelper

    @Inject
    lateinit var preferences: SharedPreferences

    private lateinit var mapView: FieldMapView
    private lateinit var rowSpinner: Spinner
    private lateinit var columnSpinner: Spinner
    private lateinit var legendTv: TextView
    private lateinit var messageTv: TextView
    private lateinit var progress: ProgressBar
    private lateinit var verticalScroll: ScrollView
    private lateinit var horizontalScroll: HorizontalScrollView

    private var studyId = 0
    private var currentEntry: String? = null

    private class FieldData(
        val attributeNames: List<String>,
        val entries: List<FieldGrid.Entry>,
        val observedTraitsByUnit: Map<String, Int>,
        val traitCount: Int
    )

    private var data: FieldData? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_field_map)

        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        InsetHandler.setupStandardInsets(findViewById(R.id.field_map_root), toolbar)
        supportActionBar?.apply {
            setTitle(R.string.field_map_title)
            setDisplayHomeAsUpEnabled(true)
            setHomeButtonEnabled(true)
        }

        mapView = findViewById(R.id.field_map_view)
        rowSpinner = findViewById(R.id.field_map_row_spinner)
        columnSpinner = findViewById(R.id.field_map_column_spinner)
        legendTv = findViewById(R.id.field_map_legend_tv)
        messageTv = findViewById(R.id.field_map_message_tv)
        progress = findViewById(R.id.field_map_progress)
        verticalScroll = findViewById(R.id.field_map_vertical_scroll)
        horizontalScroll = findViewById(R.id.field_map_horizontal_scroll)

        studyId = preferences.getInt(GeneralKeys.SELECTED_FIELD_ID, 0)
        currentEntry = intent.getStringExtra(EXTRA_CURRENT_ENTRY)

        mapView.reverseRows = preferences.getBoolean("$KEY_REVERSE.$studyId", false)
        mapView.onCellClickListener = FieldMapView.OnCellClickListener { cell -> onCellClicked(cell) }

        load()
    }

    private fun load() {
        progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val loaded = try {
                withContext(Dispatchers.IO) { loadFieldData() }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load field map", e)
                null
            }
            progress.visibility = View.GONE
            if (loaded == null) {
                showMessage(getString(R.string.field_map_load_error))
                return@launch
            }
            data = loaded
            if (loaded.attributeNames.isEmpty()) {
                showMessage(getString(R.string.field_map_no_attributes))
                return@launch
            }
            setupSpinners(loaded.attributeNames)
            render()
        }
    }

    private fun loadFieldData(): FieldData {

        val uniqueName = preferences.getString(GeneralKeys.UNIQUE_NAME, "") ?: ""

        val names = database.getAllObservationUnitAttributeNames(studyId)
            .filter { it != "geo_coordinates" }

        val entries = ArrayList<FieldGrid.Entry>()
        ObservationUnitPropertyDao.getSortedObservationUnitData(this, studyId)?.use { cursor ->
            val indices = names.associateWith { cursor.getColumnIndex(it) }
            val uniqueIndex = cursor.getColumnIndex(uniqueName)
            while (cursor.moveToNext()) {
                if (uniqueIndex < 0) break
                val uniqueId = cursor.getString(uniqueIndex) ?: continue
                val attributes = indices.mapValues { (_, index) ->
                    if (index >= 0) cursor.getString(index) else null
                }
                entries.add(FieldGrid.Entry(uniqueId, attributes))
            }
        }

        val traitIds = database.visibleTraits.map { it.id }
        val counts = FieldProgress.observedTraitsByUnit(database.db, studyId.toString(), traitIds)

        return FieldData(names, entries, counts, traitIds.toSet().size)
    }

    private fun setupSpinners(names: List<String>) {

        val (guessRow, guessColumn) = FieldGrid.guessAxes(
            names,
            preferences.getString(GeneralKeys.PRIMARY_NAME, null),
            preferences.getString(GeneralKeys.SECONDARY_NAME, null)
        )
        val row = preferences.getString("$KEY_ROW.$studyId", null)?.takeIf { it in names } ?: guessRow
        val column = preferences.getString("$KEY_COLUMN.$studyId", null)?.takeIf { it in names } ?: guessColumn

        listOf(rowSpinner to row, columnSpinner to column).forEach { (spinner, selected) ->
            spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, names).also {
                it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            spinner.setSelection(names.indexOf(selected).coerceAtLeast(0), false)
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    preferences.edit {
                        putString("$KEY_ROW.$studyId", rowSpinner.selectedItem as? String)
                        putString("$KEY_COLUMN.$studyId", columnSpinner.selectedItem as? String)
                    }
                    render()
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
    }

    private fun render() {

        val d = data ?: return
        val row = rowSpinner.selectedItem as? String ?: return
        val column = columnSpinner.selectedItem as? String ?: return

        val secondary = preferences.getString(GeneralKeys.SECONDARY_NAME, null)
        val label = secondary?.takeIf { it in d.attributeNames && it != row && it != column }
            ?: preferences.getString(GeneralKeys.PRIMARY_NAME, null)
                ?.takeIf { it in d.attributeNames && it != row && it != column }

        when (val result = FieldGrid.build(d.entries, row, column, label, d.observedTraitsByUnit, d.traitCount)) {

            is FieldGrid.Result.Ok -> {
                messageTv.visibility = View.GONE
                verticalScroll.visibility = View.VISIBLE
                mapView.setGrid(result, currentEntry)

                val totals = result.totals
                var legend = getString(R.string.field_map_legend, totals.complete, totals.partial, totals.none)
                if (result.unplaced > 0) {
                    legend += "\n" + getString(R.string.field_map_unplaced, result.unplaced)
                }
                legendTv.text = legend

                scrollToCurrent()
            }

            is FieldGrid.Result.TooManyValues ->
                showMessage(getString(R.string.field_map_too_many_values, result.attribute, result.count))

            FieldGrid.Result.Empty -> showMessage(getString(R.string.field_map_empty))
        }
    }

    private fun showMessage(message: String) {
        messageTv.text = message
        messageTv.visibility = View.VISIBLE
        verticalScroll.visibility = View.GONE
    }

    private fun scrollToCurrent() {
        mapView.post {
            mapView.currentCellCenter()?.let { (x, y) ->
                horizontalScroll.scrollTo((x - horizontalScroll.width / 2).toInt().coerceAtLeast(0), 0)
                verticalScroll.scrollTo(0, (y - verticalScroll.height / 2).toInt().coerceAtLeast(0))
            }
        }
    }

    private fun onCellClicked(cell: FieldGrid.Cell) {
        if (cell.uniqueIds.size == 1) {
            returnEntry(cell.uniqueIds.first())
            return
        }
        AlertDialog.Builder(this, R.style.AppAlertDialog)
            .setTitle(R.string.field_map_choose_entry)
            .setItems(cell.uniqueIds.toTypedArray()) { _, which -> returnEntry(cell.uniqueIds[which]) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun returnEntry(uniqueId: String) {
        setResult(RESULT_OK, Intent().apply {
            putExtra("result", uniqueId)
            putExtra("trait", -1)
            putExtra("rep", -1)
        })
        finish()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_field_map, menu)
        menu.findItem(R.id.field_map_flip_rows)?.isChecked = mapView.reverseRows
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> {
                finish()
                return true
            }
            R.id.field_map_zoom_in -> {
                mapView.zoom(ZOOM_STEP)
                return true
            }
            R.id.field_map_zoom_out -> {
                mapView.zoom(1 / ZOOM_STEP)
                return true
            }
            R.id.field_map_flip_rows -> {
                val reverse = !item.isChecked
                item.isChecked = reverse
                mapView.reverseRows = reverse
                preferences.edit { putBoolean("$KEY_REVERSE.$studyId", reverse) }
                scrollToCurrent()
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }
}
