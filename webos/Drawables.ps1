# Compile the subset of Android VectorDrawable used by our TV screens.
# All paths and gradients come from the same checked-in resources as Android.
function Convert-ReceiverPaint([string]$Property, [string]$Color, [string]$Tint) {
    if (!$Color -or $Color -eq '@android:color/transparent') { return " $Property=""none""" }
    if ($Color -notmatch '^#(?:[0-9a-f]{6}|[0-9a-f]{8})$') { throw 'Unsupported vector color' }
    $opacity = ''
    if ($Color.Length -eq 9) {
        $alpha = [Convert]::ToInt32($Color.Substring(1,2),16) / 255.0
        $alphaName = if ($Property -eq 'stop-color') {'stop-opacity'} else { "$Property-opacity" }
        $opacity = ' ' + $alphaName + '="' + $alpha.ToString('0.####',[Globalization.CultureInfo]::InvariantCulture) + '"'
        $Color = '#' + $Color.Substring(3)
    }
    if ($Tint) { $Color = $Tint }
    return " $Property=""$Color""$opacity"
}

function Export-ReceiverDrawable([string]$Folder, [string]$Destination, [string]$Name, [string]$Tint) {
    $vector = ([xml][IO.File]::ReadAllText((Join-Path $Folder "$Name.xml"))).DocumentElement
    $width = $vector.GetAttribute('android:viewportWidth')
    $height = $vector.GetAttribute('android:viewportHeight')
    $scale = if ($Name.StartsWith('home_')) { 'xMaxYMid slice' } else { 'xMidYMid meet' }
    $svg = [Text.StringBuilder]::new()
    $null = $svg.Append("<svg xmlns=""http://www.w3.org/2000/svg"" width=""$width"" height=""$height"" viewBox=""0 0 $width $height"" preserveAspectRatio=""$scale"">")
    $index = 0
    foreach ($shape in $vector.SelectNodes('.//path')) {
        $index++
        $gradient = $shape.SelectSingleNode('./*/gradient')
        $data = $shape.GetAttribute('android:pathData')
        if ($data -notmatch '^[MmZzLlHhVvCcSsQqTtAa0-9eE+.,\s-]+$') { throw "Unsupported path in $Name" }
        if ($gradient) {
            if ($gradient.type -eq 'radial') {
                $kind = 'radialGradient'
                $coords = "cx=""$($gradient.centerX)"" cy=""$($gradient.centerY)"" r=""$($gradient.gradientRadius)"""
            } else {
                $kind = 'linearGradient'
                $coords = "x1=""$($gradient.startX)"" y1=""$($gradient.startY)"" x2=""$($gradient.endX)"" y2=""$($gradient.endY)"""
            }
            $null = $svg.Append("<defs><$kind id=""g$index"" gradientUnits=""userSpaceOnUse"" $coords>")
            foreach ($stop in $gradient.SelectNodes('./item')) {
                $paint = Convert-ReceiverPaint 'stop-color' $stop.color ''
                $null = $svg.Append("<stop offset=""$($stop.offset)""$paint/>")
            }
            $null = $svg.Append("</$kind></defs>")
            $fill = " fill=""url(#g$index)"""
        } else {
            $fill = Convert-ReceiverPaint 'fill' $shape.fillColor $Tint
        }
        $stroke = Convert-ReceiverPaint 'stroke' $shape.strokeColor $Tint
        $attributes = ''
        foreach ($pair in @{strokeWidth='stroke-width';strokeLineCap='stroke-linecap';strokeLineJoin='stroke-linejoin'}.GetEnumerator()) {
            $value = $shape.GetAttribute("android:$($pair.Key)")
            if ($value) { $attributes += " $($pair.Value)=""$value""" }
        }
        if ($shape.fillType -eq 'evenOdd') { $attributes += ' fill-rule="evenodd"' }
        if ($shape.ParentNode.LocalName -eq 'group') {
            $x = [int]$shape.ParentNode.translateX
            $y = [int]$shape.ParentNode.translateY
            $attributes += " transform=""translate($x $y)"""
        }
        $null = $svg.Append("<path d=""$data""$fill$stroke$attributes/>")
    }
    $null = $svg.Append('</svg>')
    [IO.File]::WriteAllText((Join-Path $Destination "$Name.svg"), $svg.ToString(), [Text.UTF8Encoding]::new($false))
}
