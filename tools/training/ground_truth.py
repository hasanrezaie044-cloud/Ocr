"""
Verified ground truth for three captures of one physical reference form and a
helper to crop cells.
Values were read by a human (vision) inspection of the supplied images.
Blank cell -> None ; dot marker -> '.' ; unreadable -> '?'
"""

# column order is left->right in image coordinates (RTL page order)
COLS_LTR = ['serial', 'toll', 'food', 'hotel', 'highway', 'hours', 'km',
            'dest', 'origin', 'date', 'rownum']

DEST_ALIASES = {
    'فولاد و بالعکس': 'فولاد و بالعکس',
    'اصفهان': 'اصفهان',
    'فولاد': 'فولاد',
    'بهارستان': 'بهارستان',
    'بهرستان': 'بهارستان',            # the clerk spells it this way in some rows
    'کارتکس نیمه اول': 'کارتکس نیمه اول',
}

# ---------------------------------------------------------------- form D
D_ROWS = [
    dict(serial=684, km=140, dest='فولاد و بالعکس', origin='بهارستان', date='1405/05/02', rownum=1),
    dict(serial=1241, km=1120, dest='کارتکس نیمه اول', origin='کارتکس نیمه اول', date='1405/05/11', rownum=2),
    dict(serial=682, km=80, dest='اصفهان', origin='فولاد', date='1405/05/05', rownum=3),
    dict(serial=683, km=80, dest='فولاد', origin='اصفهان', date='1405/05/05', rownum=4),
    dict(serial=2782, km=80, dest='اصفهان', origin='فولاد', date='1405/05/05', rownum=5),
    dict(serial=1641, km=80, dest='فولاد', origin='اصفهان', date='1405/05/10', rownum=6),
    dict(serial=1644, km=80, dest='اصفهان', origin='فولاد', date='1405/05/10', rownum=7),
    dict(serial=1642, km=80, dest='فولاد', origin='اصفهان', date='1405/05/11', rownum=8),
    dict(serial=1643, km=80, dest='اصفهان', origin='فولاد', date='1405/05/11', rownum=9),
    dict(serial=1640, km=240, hours=15, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/12', rownum=10),
    dict(serial=1638, km=120, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/13', rownum=11),
    dict(serial=1639, km=240, hours=15, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/14', rownum=12),
    dict(serial=2551, km=80, dest='فولاد', origin='اصفهان', date='1405/05/17', rownum=13),
    dict(serial=4141, km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/17', rownum=14),
    dict(serial=2472, km=80, dest='اصفهان', origin='فولاد', date='1405/05/18', rownum=15),
    dict(serial=2552, km=80, dest='فولاد', origin='اصفهان', date='1405/05/18', rownum=16),
    dict(serial=4142, km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/18', rownum=17),
    dict(serial=4143, km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/19', rownum=18),
    dict(serial=2521, km=80, dest='اصفهان', origin='فولاد', date='1405/05/20', rownum=19),
    dict(serial=2534, km=80, dest='فولاد', origin='اصفهان', date='1405/05/20', rownum=20),
    dict(serial=2783, km=80, dest='اصفهان', origin='فولاد', date='1405/05/20', rownum=21),
    dict(serial=4144, km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/20', rownum=22),
    dict(serial=4145, km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/24', rownum=23),
    dict(serial=2473, km=80, dest='فولاد', origin='اصفهان', date='1405/05/25', rownum=24),
    dict(serial=4146, km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/25', rownum=25),
    dict(serial=3926, km=80, dest='اصفهان', origin='فولاد', date='1405/05/26', rownum=26),
    dict(serial=4147, km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/26', rownum=27),
    dict(serial=3880, km=80, dest='اصفهان', origin='فولاد', date='1405/05/27', rownum=28),
    dict(serial=3925, km=80, dest='فولاد', origin='اصفهان', date='1405/05/27', rownum=29),
    dict(serial=4148, km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/27', rownum=30),
    dict(serial=4149, km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/28', rownum=31),
    dict(serial=3924, km=80, dest='فولاد', origin='اصفهان', date='1405/05/31', rownum=32),
    dict(serial=4150, km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/31', rownum=33),
]
D_HEADER = dict(company='شرکت آتیه تعاون سپاهان', report_date='1405/06/17',
                account='صورت حساب: حسن رضائی خولنجانی', driver_code='245',
                car='41 ط 153', month='مرداد 1405', page='137 از 173')
D_TOTALS = dict(km=4900, hours=140,
                remarks_total='999,318,596')

# ---------------------------------------------------------------- form C
C_ROWS = [
    dict(km=140, dest='فولاد و بالعکس', origin='بهارستان', date='1405/05/02', rownum=1),
    dict(km=1120, dest='کارتکس نیمه اول', origin='کارتکس نیمه اول', date='1405/05/11', rownum=2),
    dict(km=80, dest='اصفهان', origin='فولاد', date='1405/05/05', rownum=3),
    dict(km=80, dest='فولاد', origin='اصفهان', date='1405/05/05', rownum=4),
    dict(km=80, dest='اصفهان', origin='فولاد', date='1405/05/05', rownum=5),
    dict(km=80, dest='فولاد', origin='اصفهان', date='1405/05/10', rownum=6),
    dict(km=80, dest='اصفهان', origin='فولاد', date='1405/05/10', rownum=7),
    dict(km=80, dest='فولاد', origin='اصفهان', date='1405/05/11', rownum=8),
    dict(km=80, dest='اصفهان', origin='فولاد', date='1405/05/11', rownum=9),
    dict(km=240, hours=15, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/12', rownum=10),
    dict(km=120, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/13', rownum=11),
    dict(km=240, hours=15, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/14', rownum=12),
    dict(km=80, dest='فولاد', origin='اصفهان', date='1405/05/17', rownum=13),
    dict(km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/17', rownum=14),
    dict(km=80, dest='اصفهان', origin='فولاد', date='1405/05/18', rownum=15),
    dict(km=80, dest='فولاد', origin='اصفهان', date='1405/05/18', rownum=16),
    dict(km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/18', rownum=17),
    dict(km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/19', rownum=18),
    dict(km=80, dest='اصفهان', origin='فولاد', date='1405/05/20', rownum=19),
    dict(km=80, dest='فولاد', origin='اصفهان', date='1405/05/20', rownum=20),
    dict(km=80, dest='اصفهان', origin='فولاد', date='1405/05/20', rownum=21),
    dict(km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/20', rownum=22),
    dict(km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/24', rownum=23),
    dict(km=80, dest='فولاد', origin='اصفهان', date='1405/05/25', rownum=24),
    dict(km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/25', rownum=25),
    dict(km=80, dest='اصفهان', origin='فولاد', date='1405/05/26', rownum=26),
    dict(km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/26', rownum=27),
    dict(km=80, dest='اصفهان', origin='فولاد', date='1405/05/27', rownum=28),
    dict(km=80, dest='فولاد', origin='اصفهان', date='1405/05/27', rownum=29),
    dict(km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/27', rownum=30),
    dict(km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/28', rownum=31),
    dict(km=80, dest='فولاد', origin='اصفهان', date='1405/05/31', rownum=32),
    dict(km=160, hours=10, dest='فولاد و بالعکس', origin='اصفهان', date='1405/05/31', rownum=33),
]
C_HEADER = dict(company='شرکت آتیه تعاون سپاهان', report_date='1405/06/17',
                account='صورت حساب: حسن رضائی خولنجانی', driver_code='245',
                car='41 ط 153', month='مرداد 1405', page=None)
C_TOTALS = dict(km=4900, hours=140)

# ---------------------------------------------------------------- form A
A_ROWS = [
    dict(serial=439, km=80, dest='فولاد', origin='اصفهان', date='1405/07/01', rownum=1),
    dict(serial=1636, highway=15000000, hours=10, km=160, dest='فولاد و بالعکس', origin='اصفهان', date='1405/07/01', rownum=2),
    dict(serial=440, highway=15000000, km=80, dest='اصفهان', origin='فولاد', date='1405/07/04', rownum=3),
    dict(serial=1637, hours=10, km=160, dest='فولاد و بالعکس', origin='اصفهان', date='1405/07/04', rownum=4),
    dict(serial=436, km=80, dest='اصفهان', origin='فولاد', date='1405/07/05', rownum=5),
    dict(serial=438, highway=15000000, km=80, dest='فولاد', origin='اصفهان', date='1405/07/05', rownum=6),
    dict(serial=1638, hours=10, km=160, dest='فولاد و بالعکس', origin='اصفهان', date='1405/07/05', rownum=7),
    dict(serial=1639, hours=10, km=160, dest='فولاد و بالعکس', origin='اصفهان', date='1405/07/06', rownum=8),
    dict(serial=437, km=60, dest='بهارستان', origin='فولاد', date='1405/07/07', rownum=9),
    dict(serial=1640, hours=10, km=160, dest='فولاد و بالعکس', origin='اصفهان', date='1405/07/07', rownum=10),
    dict(serial=1641, hours=10, km=160, dest='فولاد و بالعکس', origin='اصفهان', date='1405/07/08', rownum=11),
    dict(serial=1642, hours=10, km=160, dest='فولاد و بالعکس', origin='اصفهان', date='1405/07/12', rownum=12),
    dict(serial=2253, km=80, dest='اصفهان', origin='فولاد', date='1405/07/12', rownum=13),
    dict(serial=2254, km=80, dest='فولاد', origin='اصفهان', date='1405/07/12', rownum=14),
    dict(serial=1643, hours=10, km=160, dest='فولاد و بالعکس', origin='اصفهان', date='1405/07/13', rownum=15),
    dict(serial=2252, highway=15000000, km=80, dest='اصفهان', origin='فولاد', date='1405/07/13', rownum=16),
    dict(serial=1644, hours=10, km=160, dest='فولاد و بالعکس', origin='اصفهان', date='1405/07/14', rownum=17),
    dict(serial=2251, km=80, dest='اصفهان', origin='فولاد', date='1405/07/14', rownum=18),
    dict(serial=1645, hours=10, km=160, dest='فولاد و بالعکس', origin='اصفهان', date='1405/07/15', rownum=19),
    dict(serial=2660, km=100, dest='گل فردوس', origin='فولاد', date='1405/07/18', rownum=20),
    dict(serial=3519, hours=10, km=160, dest='فولاد و بالعکس', origin='اصفهان', date='1405/07/18', rownum=21),
    dict(serial=2659, km=80, dest='اصفهان', origin='فولاد', date='1405/07/19', rownum=22),
    dict(serial=2520, hours=10, km=160, dest='فولاد و بالعکس', origin='اصفهان', date='1405/07/19', rownum=23),
    dict(serial=2658, km=80, dest='اصفهان', origin='فولاد', date='1405/07/20', rownum=24),
    dict(serial=3521, hours=10, km=160, dest='فولاد و بالعکس', origin='اصفهان', date='1405/07/20', rownum=25),
    dict(serial=2657, highway=15000000, km=80, dest='اصفهان', origin='فولاد', date='1405/07/21', rownum=26),
    dict(serial=3522, hours=10, km=160, dest='فولاد و بالعکس', origin='اصفهان', date='1405/07/21', rownum=27),
    dict(serial=3523, hours=10, km=160, dest='فولاد و بالعکس', origin='اصفهان', date='1405/07/22', rownum=28),
    dict(serial=3524, hours=10, km=160, dest='فولاد و بالعکس', origin='اصفهان', date='1405/07/25', rownum=29),
    dict(serial=4764, highway=15000000, km=80, dest='اصفهان', origin='فولاد', date='1405/07/25', rownum=30),
    dict(serial=3525, hours=10, km=80, dest='فولاد', origin='اصفهان', date='1405/07/26', rownum=31),
    dict(serial=3526, hours=10, km=160, dest='فولاد و بالعکس', origin='اصفهان', date='1405/07/27', rownum=32),
    dict(serial=3848, km=80, dest='اصفهان', origin='فولاد', date='1405/07/27', rownum=33),
    dict(serial=3856, km=60, dest='بهارستان', origin='فولاد', date='1405/07/27', rownum=34),
    dict(serial=3527, hours=10, km=160, dest='فولاد و بالعکس', origin='اصفهان', date='1405/07/28', rownum=35),
    dict(serial=3855, km=60, dest='بهارستان', origin='فولاد', date='1405/07/28', rownum=36),
    dict(serial=4749, highway=15000000, km=80, dest='فولاد', origin='اصفهان', date='1405/07/28', rownum=37),   # hours visibly blank on scan (printed dot only) — annotation corrected
    dict(serial=4750, km=80, dest='اصفهان', origin='فولاد', date='1405/07/28', rownum=38),
]

A_HEADER = dict(company='شرکت آتیه تعاون سپاهان', report_date='1405/08/17',
                account='صورت حساب: حسن رضائی خولنجانی', driver_code='245',
                car='41 ط 153', month='مهر 1405', page='142 از 178')
A_TOTALS = dict(km=4440, hours=200, highway=105000000, note='derived from row sums; form A does not print a totals row')

FORMS = {
    'A': dict(path='SnapScanner 13-11-2026 18_51_5.jpg', rows=A_ROWS, header=A_HEADER, totals=A_TOTALS),
    'C': dict(path='۲۰۲۶۱۱۱۲_۲۳۳۵۴۷.jpg', rows=C_ROWS, header=C_HEADER, totals=C_TOTALS),
    'D': dict(path='CamScanner ۲۰۲۶-۱۱-۱۲ ۲۳.۳۰.jpg', rows=D_ROWS, header=D_HEADER, totals=D_TOTALS),
}
