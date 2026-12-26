import csv
D={r[0]:r[1] for r in csv.reader(open('cls.csv'))};I={v:k for k,v in D.items()}
Q=dict(
PRODUCT=['Watch','Footwear','Sneakers','Shoe','Handbag','Headphones','Perfume','Cosmetics','Toy','Camera','Mobile phone','Jewellery','Glasses','Sunglasses','Clock','Musical instrument','Tool','Gadget','Lego','Doll','Stuffed toy','Vase','Backpack','Hat','Hammer','Pottery','Box','Candle','Computer keyboard','Lipstick','Guitar','Ring','Knife','Scissors','Hardware'],
DRINK=['Coffee','Tea','Beer','Wine','Cocktail','Juice','Coffee cup','Drink','Wine glass','Latte','Cappuccino','Espresso','Smoothie','Milkshake','Beer glass','Champagne','Non-alcoholic beverage','Alcoholic beverage','Pint glass','Lemonade'],
CITYSCAPE=['Cityscape','Skyline','Metropolis','Downtown','Metropolitan area','Bird\'s-eye view'],
SNOW=['Snow','Winter','Blizzard','Winter storm','Glacier','Freezing','Frost'],
PLANT=['Flower','Leaf','Houseplant','Shrub','Wildflower','Garden','Tree','Flowering plant','Fern','Cactus','Moss','Autumn'],
BUILDING=['Building','House','Church','Facade','Architecture','Castle','Tower','Cottage','Skyscraper','Monument','Temple','Mosque','Bridge','Ruins'],
EVENT=['Concert','Wedding','Party','Parade','Festival','Stage','Performance','Bride','Ceremony','Protest','Carnival','Birthday'],
GROUP=['Team','Crowd','Social group','Community','Family','People','Youth','Group'],
PERSON=['Portrait','Selfie','Face','Smile','Girl','Boy','Man','Woman','Child','Portrait photography'],
SCREEN=['Television','Computer monitor','Display device','Television set','Flat panel display','Projection screen','Electronic signage','Personal computer','Laptop'],
TEXT_DOCUMENT=['Document','Text','Paper','Book','Handwriting','Letter','Newspaper','Poster','Whiteboard','Menu','Signage'],
STREET=['Street','Alley','Road','Pedestrian','Neighbourhood','Lane','Crosswalk','Pedestrian crossing','Sidewalk','Town'],
LANDSCAPE=['Landscape','Mountain','Valley','Hill','Desert','Mountain range','Grassland','Canyon','Field','Forest','Meadow'],
WATER=['Beach','Sea','River','Waterfall','Lake','Coast','Ocean','Pond','Stream'],
SKY=['Sunset','Sunrise','Cloud','Rainbow','Dusk','Cumulus','Horizon'],NIGHT_SKY=['Moon','Star','Milky way','Night sky','Full moon','Astronomical object','Moonlight'],
FIREWORKS=['Fireworks','Sparkler'],INTERIOR=['Living room','Bedroom','Kitchen','Room','Interior design','Restaurant','Office','Classroom','Library','Lobby','Bathroom','Furniture','Hall','Ceiling'],
VEHICLE=['Car','Bus','Truck','Motorcycle','Train','Bicycle','Boat','Airplane','Van','Tram','Locomotive','Ship','Scooter','Tractor'],
SPORT=['Football','Basketball','Tennis','Skiing','Running','Cycling','Surfing','Swimming','Skateboarding','Player','Baseball','Volleyball','Climbing','Ice hockey','Golf','Gymnastics','Martial arts'],
ANIMAL=['Horse','Cattle','Sheep','Elephant','Monkey','Lizard','Insect','Butterfly','Fish','Deer','Goat','Squirrel','Snake','Turtle','Lion','Spider','Frog','Zoo'],BIRD=['Bird','Duck','Parrot','Eagle','Owl','Seagull','Swan','Penguin'],PET=['Dog','Cat','Puppy','Kitten','Rabbit','Hamster'],
FOOD=['Food','Dish','Cake','Pizza','Dessert','Breakfast','Salad','Fruit','Bread','Soup','Sushi','Hamburger','Meal','Vegetable','Baking','Cookie','Ice cream'],
GENERAL=['Floor','Flooring','Tile','Wall','Wood','Metal','Concrete','Asphalt','Textile','Pattern','Rust','Brick','Gravel','Rock','Soil','Ceiling','Carpet','Plastic','Bucket','Plumbing','Door','Fence','Pipe'])
if __name__=='__main__':
    out=set()
    for c,l in Q.items():
        miss=[x for x in l if x not in I]
        if miss:print(c,'missing',miss)
        out|={I[x] for x in l if x in I}
    open('mids.txt','w').write('\n'.join(sorted(out)));print(len(out))
