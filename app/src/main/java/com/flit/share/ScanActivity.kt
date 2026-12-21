package com.flit.share

import com.journeyapps.barcodescanner.CaptureActivity
import com.journeyapps.barcodescanner.DecoratedBarcodeView

/** The library's scanner is landscape with a red line by default. This one is upright and clean. */
class ScanActivity : CaptureActivity() {
    override fun initializeContent(): DecoratedBarcodeView =
        super.initializeContent().also { it.viewFinder.setLaserVisibility(false) }
}
