. /home/user/w/mpmod/env.sh
while kill -0 $1 2>/dev/null; do sleep 0.5; done
bash /home/user/w/mpmod/batch4.sh
$m stop2
bash /home/user/w/mpmod/batch5.sh
