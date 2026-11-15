package com.dawoyan.roomik.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.dawoyan.roomik.AppViewModel
import com.dawoyan.roomik.R
import com.dawoyan.roomik.core.Materials
import com.dawoyan.roomik.core.allFloors

/** What the editor and the materials list can send out: the plan as PDF, and the rooms to elektronik. */
class Exports(val pdf: () -> Unit, val sendToElektronik: () -> Unit, val saveForElektronik: () -> Unit, val obj: () -> Unit,
    /** One board with all its loads, to a project chosen in elektronik (the same board there is replaced). */
    val sendBoard: (com.dawoyan.roomik.core.Boards.Ref) -> Unit = {})

private fun fileName(name: String) = name.replace(Regex("[^\\p{L}\\p{N} _-]"), "_").trim().ifEmpty { "plan" }

@Composable
fun rememberExports(vm: AppViewModel): Exports {
    val context = LocalContext.current
    val ru = language() == "ru"
    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val plan = vm.root ?: return@rememberLauncherForActivityResult
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri)!!.use { PlanPdf.write(context, plan, it) }
            Toast.makeText(context, R.string.pdf_saved, Toast.LENGTH_SHORT).show()
        }.onFailure { Toast.makeText(context, it.message ?: "PDF", Toast.LENGTH_LONG).show() }
    }
    val objLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("model/obj")) { uri ->
        val plan = vm.root ?: return@rememberLauncherForActivityResult
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri)!!.use { it.write(com.dawoyan.roomik.core.ObjExport.write(plan).toByteArray()) }
            Toast.makeText(context, R.string.saved_3d, Toast.LENGTH_LONG).show()
        }.onFailure { Toast.makeText(context, it.message ?: "OBJ", Toast.LENGTH_LONG).show() }
    }
    val jsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val plan = vm.root ?: return@rememberLauncherForActivityResult
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri)!!.use { it.write(Materials.elektronikFile(plan, ru).toByteArray()) }
            Toast.makeText(context, R.string.saved, Toast.LENGTH_LONG).show()
        }
    }
    return Exports(
        pdf = { vm.root?.let { pdfLauncher.launch(fileName(it.name) + ".pdf") } },
        sendToElektronik = {
            vm.root?.let { plan ->
                // Anything goes: closed rooms, open places, or just sockets and lights along open walls.
                val any = plan.allFloors.any { f -> f.points.any { it.kind != com.dawoyan.roomik.core.PointKind.BOARD } || f.places.isNotEmpty() ||
                    com.dawoyan.roomik.core.Rooms.detect(f).isNotEmpty() }
                if (!any) {
                    Toast.makeText(context, R.string.nothing_to_send, Toast.LENGTH_LONG).show()
                    return@let
                }
                if (!send(context, Materials.elektronikFile(plan, ru))) {
                    Toast.makeText(context, R.string.no_elektronik, Toast.LENGTH_LONG).show()
                    jsonLauncher.launch(fileName(plan.name) + "-elektronik.json")
                }
            }
        },
        saveForElektronik = { vm.root?.let { jsonLauncher.launch(fileName(it.name) + "-elektronik.json") } },
        obj = { vm.root?.let { objLauncher.launch(fileName(it.name) + ".obj") } },
        sendBoard = { b ->
            vm.root?.let { plan ->
                if (!send(context, Materials.elektronikBoardFile(plan, b, ru))) Toast.makeText(context, R.string.no_elektronik, Toast.LENGTH_LONG).show()
            }
        },
    )
}

/** Hands the rooms to elektronik, which asks where to attach them. False when elektronik is not installed. */
private fun send(context: Context, json: String): Boolean = try {
    context.startActivity(
        Intent("com.dawoyan.elektronik.ATTACH_ROOMS").setPackage("com.dawoyan.elektronik").putExtra("json", json)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
    true
} catch (e: ActivityNotFoundException) {
    false
}
