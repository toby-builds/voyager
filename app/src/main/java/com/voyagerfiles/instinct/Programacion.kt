package com.voyagerfiles.instinct

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context

object Programacion {
    private const val ID_PERIODICO = 4101
    private const val ID_AL_ABRIR = 4102

    fun programar(context: Context) {
        val programador = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
            ?: return
        val componente = ComponentName(context, InstinctJobService::class.java)
        val periodico = JobInfo.Builder(ID_PERIODICO, componente)
            .setPeriodic(15L * 60L * 1000L)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .build()
        val alAbrir = JobInfo.Builder(ID_AL_ABRIR, componente)
            .setMinimumLatency(1000L)
            .setOverrideDeadline(5000L)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .build()
        programador.schedule(periodico)
        programador.schedule(alAbrir)
    }
}
