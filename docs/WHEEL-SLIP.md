# Wheel RPM and braking analysis / Обороты и торможение по колёсам

## В панели анализа

Под давлением каждой шины видны обороты на выбранный момент записи. Расчёт использует четыре отдельных канала, предполагая, что игра передаёт угловую скорость в рад/с. Привязку к передней левой, передней правой, задней левой и задней правой шинам нужно подтвердить на размеченном заезде. Для отсутствующего значения панель показывает прочерк.

Янтарный контур у отдельного колеса отмечает длительное замедление его вращения при торможении по прямой. Панель оценивает радиус качения по участкам той же записи с небольшим газом, отпущенным тормозом и почти прямым рулём. Нужно хотя бы 25 подходящих отсчётов. При недостаточной калибровке, сильном повороте руля или слабом торможении обороты по-прежнему видны, если их записала игра. В этих условиях оценка блокировки недоступна.

Для проверки в симуляторе полезен один заезд с записью экрана. Несколько секунд проедь по прямой накатом на скорости выше 36 км/ч с отпущенными педалями, выполни плавное и резкое торможение по прямой, затем войди в поворот с отпусканием тормоза. Укажи машину, версию игры и состояние ABS. Сопоставь время событий с показаниями HUD или реплеем, где видны колёса.

## Offline CSV analysis

Сценарий совмещает тормоз, скорость кузова и четыре предполагаемые угловые скорости колёс на шкале времени записи. Он выводит интервалы сильного замедления вращения колеса относительно движения машины во время прямолинейного торможения. Номера 0–3 обозначают каналы в файле. Для подтверждения блокировки и привязки номера к конкретному колесу нужен контрольный заезд с синхронной отметкой в симуляторе.

From the extracted Windows package or the repository root, use Python 3.9+ and a completed Rally recording. For a finalized partial capture the script reports that it is analyzing the saved prefix. The script reads the adjacent compact channels CSV or a diagnostic raw probe. A legacy primary CSV by itself has no wheel data.

```powershell
python tools/wheel_slip.py "D:\Runs\run.csv" --samples "D:\Runs\samples.csv"
```

Candidate intervals appear on standard output, one row per wheel and interval. Add `> events.csv` to save them. The optional `--samples` CSV contains recording-relative seconds, car speed, brake input (0–1), longitudinal body velocity, all four raw wheel channels and their estimated under-rotation fractions. It requires a new output path. The compact reader matches brake, throttle and steering to the nearest primary sample within 10 ms of each physics read midpoint. The raw probe already contains those inputs in the same observation.

For each wheel index, the script estimates an effective radius as the median of forward body speed divided by the candidate angular speed. It uses at least 25 distinct physics samples with forward speed ≥10 m/s, sideways speed ≤10% of forward speed, absolute steering input ≤0.15, brake <2%, throttle <40% and all four wheel channels >1. If a short run contains too little coasting, supply a separate recording of the same car with the same tyre setup using `--calibration "D:\Runs\coast.csv"`. For long runs the median uses a deterministic uniform sample of up to 4,096 qualifying observations. The radii on standard error are estimates in metres under the rad/s assumption. The raw layout follows field families in the [AC shared-memory reference](https://labs.assettocorsa.jp/documents/reference/shared_memory).

Under-rotation is `1 − effective_radius × abs(wheel_angular_speed) / forward_body_speed`. Zero corresponds to calibrated rolling speed, 1 to a stationary wheel, and a negative value to a wheel turning faster than the reference. The script reports a candidate when the fraction reaches 0.60, brake input reaches 50%, and both conditions persist for at least 100 ms within the same forward-speed, steering and sideways-speed bounds. Missing observations, counter resets and gaps over 60 ms break an interval. These exploratory thresholds identify stretches to review. Wheel unloading, surface changes and the choice of calibration run can affect the result.

В графике из `--samples` видны показания и вне выбранных интервалов, в том числе исходные скорости колёс в поворотах. Пустое значение доли скольжения означает, что эпизод вышел за условия оценки. Момент оптимального отпускания тормоза требует отдельного сравнения заездов.
