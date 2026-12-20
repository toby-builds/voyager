package com.voyagerfiles.instinct

import android.app.job.JobParameters
import android.app.job.JobService

class InstinctJobService : JobService() {
    override fun onStartJob(parametros: JobParameters?): Boolean {
        val contexto = applicationContext
        Thread {
            try {
                Trabajo.ejecutar(contexto)
            } finally {
                jobFinished(parametros, false)
            }
        }.start()
        return true
    }

    override fun onStopJob(parametros: JobParameters?): Boolean = true
}
